/*
 * Copyright (c) 2001-2026 Convertigo SA.
 *
 * This program  is free software; you  can redistribute it and/or
 * Modify  it  under the  terms of the  GNU  Affero General Public
 * License  as published by  the Free Software Foundation;  either
 * version  3  of  the  License,  or  (at your option)  any  later
 * version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY;  without even the implied warranty of
 * MERCHANTABILITY  or  FITNESS  FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public
 * License along with this program;
 * if not, see <http://www.gnu.org/licenses/>.
 */

package com.twinsoft.convertigo.engine.sqlcrud;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.apache.commons.codec.digest.DigestUtils;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.Text;

import com.twinsoft.convertigo.beans.common.XMLVector;
import com.twinsoft.convertigo.beans.connectors.SqlConnector;
import com.twinsoft.convertigo.beans.core.DatabaseObject;
import com.twinsoft.convertigo.beans.core.Project;
import com.twinsoft.convertigo.beans.core.Sequence;
import com.twinsoft.convertigo.beans.core.Transaction;
import com.twinsoft.convertigo.beans.sequences.GenericSequence;
import com.twinsoft.convertigo.beans.steps.TransactionStep;
import com.twinsoft.convertigo.beans.steps.XMLCopyStep;
import com.twinsoft.convertigo.beans.transactions.SqlTransaction;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.enums.Accessibility;
import com.twinsoft.convertigo.engine.util.StringUtils;
import com.twinsoft.convertigo.engine.util.XMLUtils;

/**
 * What the Design tab of the SQL connector editor does with the selected tables, without its user interface: the
 * generated transactions are added, their sequences created and the NGX user interface generated. The editor and
 * the tests call the same code.
 */
public final class SqlCrudGeneration {

	private SqlCrudGeneration() {
	}

	private static final String DEFINITION_VERSION = "v1";
	private static final String GENERATED_TRANSACTION = "Generated SQL CRUD transaction. Definition " + DEFINITION_VERSION + " SHA-256: ";
	private static final String GENERATED_SEQUENCE = "Generated SQL CRUD wrapper. Definition " + DEFINITION_VERSION + " SHA-256: ";
	/** Comments of the 8.4.8 development builds, whose digest covered the whole serialization of the bean. */
	private static final List<String> PRE_V1_COMMENTS = List.of("Generated SQL CRUD transaction. Definition SHA-256: ",
			"Generated SQL CRUD wrapper. Definition SHA-256: ");

	/**
	 * Properties of the definition v1, frozen: a property added to a bean later does not change the digest of the
	 * objects generated before. Comments and descriptions are not part of the definition. A new version of the
	 * definition must keep this one to recognize the objects generated with it.
	 */
	private static final Set<String> DEFINITION_V1_PROPERTIES = Set.of(
			"name",
			// SqlTransaction and its requestable settings
			"sqlQuery", "crudQuery", "xmlOutput", "xmlGrouping", "maxResult", "autoCommit", "xmlDefaultRowTagname",
			"xmlDefaultColumnTagname", "generateJsonTypes", "bIncludeCertificateGroup", "accessibility", "sheetLocation",
			"responseTimeout", "encodingCharSet", "responseExpiryDate", "authenticatedUserAsCacheKey", "billable",
			"clientCachable", "secureConnectionRequired", "addStatistics", "authenticatedContextRequired",
			// variables
			"value", "visibility", "bSoapArray", "required", "wsdl", "personalizable", "cachedKey", "schemaType",
			"isFileUpload", "xmlTypeAffectation",
			// sequence and steps
			"includeResponseElement", "autoStart", "jsonNativeOutput", "nativeExecution", "sourceTransaction",
			"connectionStringDefinition", "sourceDefinition", "isEnabled", "output", "schemaDataType",
			"xmlComplexTypeAffectation", "xmlSimpleTypeAffectation", "xmlElementRefAffectation");

	private record Change(Transaction previous, SqlTransaction replacement, Sequence previousSequence, GenericSequence replacementSequence) {}

	@FunctionalInterface
	private interface Undo {
		void run() throws EngineException;
	}

	/** Stages all replacements for a table before changing its project. */
	public static boolean installTransactions(SqlConnector connector, List<SqlTransaction> candidates, boolean override,
			Accessibility accessibility, boolean authenticated, boolean generateSequences) throws EngineException {
		var project = connector.getProject();
		synchronized (project) {
			var changes = new ArrayList<Change>();
			for (var candidate : candidates) {
				var name = candidate.getName();
				var previous = connector.getTransactionByName(name);
				var previousSequence = findSequence(project, name);
				var target = connector.getQName() + "." + name;
				if (previous != null && !sameTable(previous, candidate)) {
					throw new EngineException("Transaction " + target + " already exists for another table or has no generated table identity. "
							+ "Review the existing transaction, sequence and application before migrating them together.");
				}
				var transaction = previous == null || override ? candidate : null;
				// NGX alone reuses existing wrappers and their transaction contract.
				if (accessibility != null && !generateSequences && previousSequence != null && previous != null) {
					transaction = null;
				}
				if (transaction != null) {
					if (previous instanceof SqlTransaction sql && !isManagedTransaction(sql) && !isUnchangedLegacy(sql, transaction)) {
						throw new EngineException("Transaction " + target
								+ " already exists and has a different or customized definition.");
					}
					transaction.setComment(GENERATED_TRANSACTION + definitionDigest(transaction));
				}
				GenericSequence sequence = null;
				if (accessibility != null) {
					if (previousSequence != null && !isManagedSequence(previousSequence, target)
							&& !isUnchangedLegacySequence(previousSequence, target, previous instanceof SqlTransaction sql ? sql : candidate)) {
						throw new EngineException("Sequence " + previousSequence.getQName() + " already exists and has a different or customized definition.");
					}
					if (previousSequence == null || override && generateSequences) {
						sequence = buildSequence(transaction == null ? (SqlTransaction) previous : transaction,
								target, accessibility, authenticated);
					}
				}
				if (sequence != null || transaction != null) {
					changes.add(new Change(previous, transaction, previousSequence, sequence));
				}
			}

			var undo = new ArrayDeque<Undo>();
			var schemas = new ArrayList<Runnable>();
			try {
				for (var change : changes) {
					if (change.replacement() != null) {
						var replacement = change.replacement();
						var schema = replacement.takePendingSchemaTypes();
						if (schema != null) {
							schemas.add(() -> replacement.writeSchemaToFile(schema));
						}
						if (change.previous() != null && change.previous().isDefault) {
							replacement.isDefault = true;
							undo.push(() -> connector.setDefaultTransaction(change.previous()));
						}
						replace(connector, change.previous(), replacement, undo);
					}
					if (change.replacementSequence() != null) {
						replace(project, change.previousSequence(), change.replacementSequence(), undo);
					}
				}
			} catch (EngineException | RuntimeException e) {
				while (!undo.isEmpty()) {
					try {
						undo.pop().run();
					} catch (EngineException | RuntimeException undoFailure) {
						e.addSuppressed(undoFailure);
					}
				}
				throw e;
			}
			schemas.forEach(Runnable::run);
			return !changes.isEmpty();
		}
	}

	private static void replace(DatabaseObject parent, DatabaseObject previous, DatabaseObject replacement, ArrayDeque<Undo> undo)
			throws EngineException {
		if (previous != null) {
			parent.remove(previous);
			undo.push(() -> parent.add(previous));
		}
		parent.add(replacement);
		undo.push(() -> parent.remove(replacement));
	}

	/** Reports older objects by generated name. Their origin and customizations must be reviewed before migration. */
	public static List<String> legacyMigrationWarnings(SqlConnector connector, SqlTableInfo table) throws EngineException {
		var warnings = new ArrayList<String>();
		var prefix = StringUtils.normalize(table.getTableName()) + "_";
		for (var verb : List.of("COUNT", "LIST", "SELECT", "INSERT", "UPDATE", "DELETE")) {
			var name = prefix + verb;
			if (!(connector.getTransactionByName(name) instanceof SqlTransaction sql) || !sql.getCrudQuery().isEmpty()) {
				continue;
			}
			var sequence = findSequence(connector.getProject(), name);
			var message = "Review " + sql.getQName() + " before migration";
			if (sequence != null) {
				message += " with sequence " + sequence.getQName() + " and its callers";
			}
			if (!table.allows(verb)) {
				message += ". This operation remains available in the project, and the current generator omits it for this table";
			}
			warnings.add(message + ".");
		}
		return warnings;
	}

	private static boolean sameTable(Transaction previous, SqlTransaction candidate) throws EngineException {
		if (!(previous instanceof SqlTransaction sql)) {
			return false;
		}
		if (sql.getCrudQuery().isEmpty() || candidate.getCrudQuery().isEmpty()) {
			return sql.getCrudQuery().equals(candidate.getCrudQuery());
		}
		return SqlCrudQuery.parse(sql.getCrudQuery()).table().equals(SqlCrudQuery.parse(candidate.getCrudQuery()).table());
	}

	private static boolean isManagedTransaction(SqlTransaction transaction) throws EngineException {
		return transaction.getComment().startsWith(GENERATED_TRANSACTION)
				&& transaction.getComment().equals(GENERATED_TRANSACTION + definitionDigest(transaction));
	}

	/**
	 * An object generated before the definition digest (8.4.7 and earlier) has no comment; one generated by an 8.4.8
	 * development build has its former digest. It is replaced like a generated object when its definition is the one
	 * the generator gives today.
	 */
	private static boolean isUnchangedLegacy(DatabaseObject previous, DatabaseObject generated) throws EngineException {
		var comment = previous.getComment();
		return (comment.isEmpty() || PRE_V1_COMMENTS.stream().anyMatch(comment::startsWith))
				&& definitionDigest(previous).equals(definitionDigest(generated));
	}

	private static boolean isUnchangedLegacySequence(Sequence sequence, String target, SqlTransaction transaction) throws EngineException {
		return sequence instanceof GenericSequence
				&& sequence.getAllSteps().size() == 2
				&& sequence.getAllSteps().get(0) instanceof TransactionStep step
				&& target.equals(step.getSourceTransaction())
				&& isUnchangedLegacy(sequence, buildSequence(transaction, target, sequence.getAccessibility(),
						sequence.getAuthenticatedContextRequired()));
	}

	static Sequence findSequence(Project project, String name) {
		return project.getSequencesList().stream().filter(s -> s.getName().equalsIgnoreCase(name)).findFirst().orElse(null);
	}

	static boolean isManagedSequence(Sequence sequence, String target) throws EngineException {
		return sequence instanceof GenericSequence && sequence.getComment().startsWith(GENERATED_SEQUENCE)
				&& sequence.getAllSteps().size() == 2
				&& sequence.getAllSteps().get(0) instanceof TransactionStep step
				&& target.equals(step.getSourceTransaction())
				&& sequence.getComment().equals(GENERATED_SEQUENCE + definitionDigest(sequence));
	}

	/** Creates a missing wrapper. Existing wrappers can be replaced by an explicit generation with Override. */
	public static GenericSequence createSequence(SqlTransaction transaction, Accessibility accessibility, boolean authenticated)
			throws EngineException {
		var connector = (SqlConnector) transaction.getParent();
		installTransactions(connector, List.of(transaction), false, accessibility, authenticated, true);
		return (GenericSequence) findSequence(connector.getProject(), transaction.getName());
	}

	private static GenericSequence buildSequence(SqlTransaction transaction, String target, Accessibility accessibility, boolean authenticated)
			throws EngineException {
		var sequence = new GenericSequence();
		sequence.setName(transaction.getName());
		sequence.setAccessibility(accessibility);
		sequence.setAuthenticatedContextRequired(authenticated);
		sequence.bNew = true;
		sequence.hasChanged = true;

		var transactionStep = new TransactionStep();
		transactionStep.setSourceTransaction(target);
		sequence.add(transactionStep);
		transactionStep.importVariableDefinition(transaction);
		transactionStep.exportVariableDefinition(transaction);

		var xmlCopyStep = new XMLCopyStep();
		var source = new XMLVector<String>();
		source.add(Long.toString(transactionStep.priority));
		source.add("./document/sql_output[row]/*|./document/sql_output[not(row)]|./document/error");
		xmlCopyStep.setSourceDefinition(source);
		sequence.add(xmlCopyStep);
		sequence.setComment(GENERATED_SEQUENCE + definitionDigest(sequence));
		return sequence;
	}

	/**
	 * SHA-256 of the definition v1: class, then the properties of {@link #DEFINITION_V1_PROPERTIES} sorted by name,
	 * of the object and of its children. The steps referenced by a source are written by their position in the
	 * sequence, not by their priority, which a new object does not keep.
	 */
	static String definitionDigest(DatabaseObject object) throws EngineException {
		var steps = new HashMap<String, String>();
		if (object instanceof Sequence sequence) {
			for (var step : sequence.getAllSteps()) {
				steps.put(Long.toString(step.priority), "step:" + steps.size());
			}
		}
		var definition = new StringBuilder("SQL CRUD definition ").append(DEFINITION_VERSION).append('\n');
		appendDefinition(XMLUtils.getDefaultDocumentBuilder().newDocument(), definition, object, 0, steps);
		return DigestUtils.sha256Hex(definition.toString());
	}

	private static void appendDefinition(Document document, StringBuilder definition, DatabaseObject object, int depth,
			Map<String, String> steps) throws EngineException {
		definition.append(depth).append(' ').append(object.getClass().getName()).append('\n');
		var properties = new TreeMap<String, String>();
		for (var child = object.toXml(document).getFirstChild(); child != null; child = child.getNextSibling()) {
			if (child instanceof Element property && property.getTagName().equals("property")
					&& DEFINITION_V1_PROPERTIES.contains(property.getAttribute("name"))) {
				var name = property.getAttribute("name");
				var value = new StringBuilder();
				for (var node = property.getFirstChild(); node != null; node = node.getNextSibling()) {
					appendValue(value, node, name.equals("sourceDefinition") ? steps : Map.of());
				}
				properties.put(name, value.toString());
			}
		}
		properties.forEach((name, value) -> definition.append(depth).append(' ').append(name).append('=').append(value).append('\n'));
		for (var child : object.getAllChildren()) {
			appendDefinition(document, definition, child, depth + 1, steps);
		}
	}

	private static void appendValue(StringBuilder value, Node node, Map<String, String> steps) {
		if (node instanceof Element element) {
			value.append('<').append(element.getTagName());
			var attributes = new TreeMap<String, String>();
			for (int i = 0; i < element.getAttributes().getLength(); i++) {
				var attribute = element.getAttributes().item(i);
				attributes.put(attribute.getNodeName(), steps.getOrDefault(attribute.getNodeValue(), attribute.getNodeValue()));
			}
			attributes.forEach((name, text) -> value.append(' ').append(name).append('=').append(text.length()).append(':').append(text));
			value.append('>');
			for (var child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
				appendValue(value, child, steps);
			}
			value.append("</").append(element.getTagName()).append('>');
		} else if (node instanceof Text text) {
			var data = steps.getOrDefault(text.getData(), text.getData());
			value.append(data.length()).append(':').append(data);
		}
	}

	/**
	 * Generates the NGX user interface of the tables of a connector, once the library is in the workspace
	 * ({@link NgxCrudLibrary#importIfMissing} and {@link NgxCrudLibrary#check}), and adds the project reference to it if
	 * needed. Returns the report shown to the developer: what was created or skipped, and why.
	 */
	public static String generateUserInterface(Project project, SqlConnector connector, List<SqlTableInfo> tables, boolean withPage) throws EngineException {
		var referenceAdded = NgxCrudLibrary.ensureReference(project);
		var report = new StringBuilder();
		for (var info : tables) {
			var tableName = info.getIdentity().displayName();
			try {
				var result = new NgxCrudGenerator(project, connector, info).generate(withPage);
				report.append(tableName).append(": ");
				if (result.isSkipped()) {
					report.append("skipped, ").append(result.getSkipReason());
				} else {
					report.append("shared component ").append(result.getComponent().getName());
					if (result.getForm() != null) {
						report.append(", form ").append(result.getForm().getName());
					}
					if (result.getPage() != null) {
						report.append(" and page ").append(result.getPage().getName());
					}
					report.append(" created");
				}
				report.append('\n');
				if (!result.isSkipped()) {
					for (var warning : result.getWarnings()) {
						report.append("  - ").append(warning).append('\n');
					}
				}
			} catch (Exception e) {
				report.append(tableName).append(": failed, ").append(e.getMessage()).append('\n');
			}
		}
		if (referenceAdded) {
			report.append("\nReference to ").append(CrudUiDefaults.LIB_PROJECT_NAME).append(" added (").append(CrudUiDefaults.LIB_VERSION).append(").");
		}
		return report.toString();
	}
}
