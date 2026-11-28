# Migrate a generated SQL CRUD project

Work on a copy of the project and keep the original export. Select the table on the SQL connector's Design tab. Generation reports transactions with legacy names and no generated table identity, along with any matching sequences. Review their SQL, variables, settings and callers before moving them. The report also identifies legacy operations that the current table metadata would omit.

1. Record the callable names, access and authentication settings, transaction variables, response shape and any changes to the generated NGX shared component, forms and pages.
2. Move the old objects aside in the project copy and generate the transactions, sequence wrappers and NGX interface in the same pass. Transfer reviewed business rules into separate requestables or deliberately customized wrappers.
3. Update the callers together. Map a legacy `order_by` value to the generated sort column and direction inputs. Test stable paging and nullable values. Where compatibility is required, retain a wrapper under the old public name that maps supported inputs to the new contract.
4. Review access to old write operations on tables without a verified key. Retire those endpoints when they should no longer be available. Test existing HTTP clients, the generated UI and the effective permissions before deploying the copy.

## Regenerate with Override

The Design tab writes a definition digest in the comment of each transaction and sequence wrapper it generates. Override, and the generation of a missing wrapper, replace an existing object only in two cases:

- the object still carries its digest and its definition has not changed since its generation;
- the object comes from 8.4.7 or earlier: its comment is empty and its definition is the one the generator gives today, as for an unchanged stored procedure or function transaction and its wrapper.

Any other object is kept and the generation reports it: a changed query, variable or setting, a comment written by the developer, or an object generated from an older definition of the table. Rename or move it aside to generate it again. The digest covers the name, the query, the CRUD definition, the settings and the variables of the transaction, and the settings, variables and steps of the wrapper; it ignores the comments and descriptions.
