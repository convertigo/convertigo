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

package com.twinsoft.convertigo.engine.admin.services.scheduler;

import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.http.HttpServletRequest;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

import com.twinsoft.convertigo.beans.scheduler.AbstractBase;
import com.twinsoft.convertigo.beans.scheduler.AbstractConvertigoJob;
import com.twinsoft.convertigo.beans.scheduler.AbstractJob;
import com.twinsoft.convertigo.beans.scheduler.AbstractSchedule;
import com.twinsoft.convertigo.beans.scheduler.JobGroupJob;
import com.twinsoft.convertigo.beans.scheduler.ScheduleCron;
import com.twinsoft.convertigo.beans.scheduler.ScheduleRunNow;
import com.twinsoft.convertigo.beans.scheduler.ScheduledJob;
import com.twinsoft.convertigo.beans.scheduler.SchedulerXML;
import com.twinsoft.convertigo.beans.scheduler.SequenceConvertigoJob;
import com.twinsoft.convertigo.beans.scheduler.TransactionConvertigoJob;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.admin.services.ServiceException;
import com.twinsoft.convertigo.engine.admin.services.XmlService;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.util.ServiceUtils;
import com.twinsoft.convertigo.engine.scheduler.SchedulerManager;
import com.twinsoft.convertigo.engine.util.GenericUtils;

@ServiceDefinition(
		name = "CreateScheduledElements",
		roles = { Role.WEB_ADMIN, Role.SCHEDULER_CONFIG },
		parameters = {
				@ServiceParameterDefinition(
						name = "type",
						description = "the kind of element",
						required = true,
						values = { "schedulerNewScheduledJob", "schedulerNewTransactionConvertigoJob", "schedulerNewSequenceConvertigoJob", "schedulerNewJobGroupJob", "schedulerNewScheduleCron", "schedulerNewScheduleRunNow" }
					),
				@ServiceParameterDefinition(
						name = "edit",
						description = "any value to change the element named exname"
					),
				@ServiceParameterDefinition(
						name = "stateOnly",
						description = "true with edit to change only the enabled state of the element: its other values stay as they are",
						type = ServiceParameterDefinition.Type.BOOLEAN
					),
				@ServiceParameterDefinition(
						name = "category",
						description = "the category of a listed element; any value with edit is read as stateOnly, for the consoles up to 8.4.9"
					),
				@ServiceParameterDefinition(
						name = "del",
						description = "any value to delete the element named exname"
					),
				@ServiceParameterDefinition(
						name = "exname",
						description = "the current name of the element, to change or delete it"
					),
				@ServiceParameterDefinition(
						name = "name",
						description = "the name of the element",
						required = true
					),
				@ServiceParameterDefinition(
						name = "description",
						description = "the description of the element",
						required = true
					),
				@ServiceParameterDefinition(
						name = "enabled",
						description = "true to enable the element",
						type = ServiceParameterDefinition.Type.BOOLEAN,
						required = true
					),
				@ServiceParameterDefinition(
						name = "jobName",
						description = "the job; required for a scheduled job"
					),
				@ServiceParameterDefinition(
						name = "scheduleName",
						description = "the schedule; required for a scheduled job"
					),
				@ServiceParameterDefinition(
						name = "cron",
						description = "the cron expression; required for a cron schedule"
					),
				@ServiceParameterDefinition(
						name = "parallelJob",
						description = "the number of jobs run in parallel; required for a job group",
						type = ServiceParameterDefinition.Type.INTEGER
					),
				@ServiceParameterDefinition(
						name = "jobsname",
						description = "a job of the job group",
						multiple = true
					),
				@ServiceParameterDefinition(
						name = "context",
						description = "the context name; required for a transaction or sequence job"
					),
				@ServiceParameterDefinition(
						name = "project",
						description = "the project; required for a transaction or sequence job"
					),
				@ServiceParameterDefinition(
						name = "writeOutput",
						description = "true to write the output; required for a transaction or sequence job",
						type = ServiceParameterDefinition.Type.BOOLEAN
					),
				@ServiceParameterDefinition(
						name = "connector",
						description = "the connector, for a transaction job"
					),
				@ServiceParameterDefinition(
						name = "transaction",
						description = "the transaction, for a transaction job"
					),
				@ServiceParameterDefinition(
						name = "sequence",
						description = "the sequence, for a sequence job"
					),
				@ServiceParameterDefinition(
						name = "requestable_parameter_*",
						description = "a parameter of the transaction or the sequence, after the prefix",
						multiple = true
					),
				@ServiceParameterDefinition(
						name = "parameters",
						description = "the test case to run instead of the parameters, 0 for none"
					)
		},
		returnValue = "the result, or the problems of the element",
		description = "Creates, changes or deletes a job, a schedule or a scheduled job."
	)
public class CreateScheduledElements extends XmlService {
	static private Pattern prefixPattern = Pattern.compile("requestable_parameter_(.*)");
	
	private enum Type {
		schedulerNewScheduledJob (ScheduledJob.class),
		schedulerNewTransactionConvertigoJob (TransactionConvertigoJob.class),
		schedulerNewSequenceConvertigoJob (SequenceConvertigoJob.class),
		schedulerNewJobGroupJob (JobGroupJob.class),
		schedulerNewScheduleCron (ScheduleCron.class),
		schedulerNewScheduleRunNow (ScheduleRunNow.class);
		
		Class<? extends AbstractBase> c;
		
		Type(Class<? extends AbstractBase> c) {
			this.c = c;
		}
	}

	protected void getServiceResult(HttpServletRequest request, Document document) throws Exception {
		SchedulerManager schedulerManager = Engine.theApp.schedulerManager;
		synchronized (schedulerManager) {
			update(schedulerManager, request, document);
		}
	}

	private void update(SchedulerManager schedulerManager, HttpServletRequest request, Document document) throws Exception {
		SchedulerXML schedulerXML = schedulerManager.getSchedulerXML();
		
		boolean edit = (request.getParameter("edit") != null);
		boolean del = (request.getParameter("del") != null);
		// The switch of an element changes its state only. The console up to 8.4.9 sends back the row of the list, told by
		// its category that no edit form has, without the parameters nor the members in the form this service reads.
		boolean stateOnly = edit && ("true".equals(request.getParameter("stateOnly")) || request.getParameter("category") != null);
		
		Type type = null;
		try {
			type = Type.valueOf(request.getParameter("type"));
		} catch (Exception e) {
			throw new ServiceException("invalide \"type\" parameter");
		}

		Element rootElement = document.getDocumentElement();
		AbstractBase ab = null;
		Exception eProb = null;
		try {
			if (edit || del) {
				String exname = ServiceUtils.getRequiredParameter(request, "exname");
				if (ScheduledJob.class.isAssignableFrom(type.c)) {
					ab = schedulerXML.getScheduledJob(exname);
				} else if (AbstractSchedule.class.isAssignableFrom(type.c)) {
					ab = schedulerXML.getSchedule(exname);
				} else if (AbstractJob.class.isAssignableFrom(type.c)) {
					ab = schedulerXML.getJob(exname);
				}
				
				if (del) {
					schedulerXML.delAbstractBase(ab);
					ab = null;
				}
			} else {
				ab = type.c.getConstructor().newInstance();
			}
			
			if (ab != null && stateOnly) {
				ab.setEnable("true".equals(ServiceUtils.getRequiredParameter(request, "enabled")));
			} else if (ab != null) {
				String exName = ab.getName();
				String name = ServiceUtils.getRequiredParameter(request, "name");
				ab.setName(name);
				ab.setDescription(ServiceUtils.getRequiredParameter(request, "description"));
				ab.setEnable("true".equals(ServiceUtils.getRequiredParameter(request, "enabled")));
				
				if (ScheduledJob.class.isAssignableFrom(type.c)) {
					ScheduledJob sj = (ScheduledJob) ab;
					sj.setJob(schedulerXML.getJob(ServiceUtils.getRequiredParameter(request, "jobName")));
					sj.setSchedule(schedulerXML.getSchedule(ServiceUtils.getRequiredParameter(request, "scheduleName")));
				} else if (AbstractSchedule.class.isAssignableFrom(type.c)) {
					AbstractSchedule as = (AbstractSchedule) ab;
					if (ScheduleCron.class.isAssignableFrom(type.c)) {
						ScheduleCron sc = (ScheduleCron) as;
						sc.setCron(ServiceUtils.getRequiredParameter(request, "cron"));
					}
				} else if (AbstractJob.class.isAssignableFrom(type.c)) {
					AbstractJob aj = (AbstractJob) ab;
					if (JobGroupJob.class.isAssignableFrom(type.c)) {
						JobGroupJob jgj = (JobGroupJob) aj;
						jgj.setParallelJob(Integer.parseInt(ServiceUtils.getRequiredParameter(request, "parallelJob")));
						jgj.delAllJobs();

						String[] jobsName = request.getParameterValues("jobsname");
						if (jobsName != null) {
							for (String jobname : jobsName) {
								AbstractJob jobToAdd = schedulerXML.getJob(jobname);
								if (jobToAdd != null) {
									jgj.addJob(jobToAdd);
								}
							}
						}
					} else if (AbstractConvertigoJob.class.isAssignableFrom(type.c)) {
						AbstractConvertigoJob acj = (AbstractConvertigoJob) aj;
						acj.setContextName(ServiceUtils.getRequiredParameter(request, "context"));
						acj.setProjectName(ServiceUtils.getRequiredParameter(request, "project"));
						acj.setWriteOutput("true".equals(ServiceUtils.getRequiredParameter(request, "writeOutput")));
						
						if (TransactionConvertigoJob.class.isAssignableFrom(type.c)) {
							TransactionConvertigoJob tcj = (TransactionConvertigoJob) acj;
							tcj.setConnectorName(ServiceUtils.getParameter(request, "connector", ""));
							tcj.setTransactionName(ServiceUtils.getParameter(request, "transaction", ""));
						} else if (SequenceConvertigoJob.class.isAssignableFrom(type.c)) {
							SequenceConvertigoJob scj = (SequenceConvertigoJob) acj;
							scj.setSequenceName(ServiceUtils.getParameter(request, "sequence", ""));
						}
						
						Map<String, String[]> parameters = new HashMap<String, String[]>();					
						Matcher prefix = prefixPattern.matcher("");
						for (String pname : Collections.list(GenericUtils.<Enumeration<String>>cast(request.getParameterNames()))) {
							prefix.reset(pname);
							if (prefix.find()) {
								String para_name = prefix.group(1);
								String[] values = request.getParameterValues(pname);
	//							for (String value : values) {
	//								parameters.put(para_name, value);
								parameters.put(para_name, values);
	//							}
							}
							
							if (pname.equals("parameters")){
								String value = request.getParameter(pname);
								if (!value.equals("0")) {
									parameters.put("__testcase", new String[]{ value });
								}
							}
						}	
						
						acj.setParameters(parameters);
					}
				}
				
				List<String> problems = schedulerXML.checkProblems(ab);
				
				if (exName.equals(name) && edit) {
					problems.remove(SchedulerXML.prob_alreadyExist);
				}
				
				if (problems.size() > 0) {
					for (String problem : problems) {
						rootElement.appendChild(document.createElement("problem")).appendChild(document.createTextNode(problem));
					}
					throw (eProb = new Exception("problem!"));
				} else {
					if (!edit) {
						schedulerXML.addAbstractBase(ab);
					}
				}
			}
			
			schedulerManager.save();
			schedulerManager.refreshJobs();
			ServiceUtils.addMessage(document, "Scheduler successfully updated", "success");
		} catch (Exception e) {
			schedulerManager.load();
			if (e != eProb) {
				throw e;
			}
		}
	}
}
