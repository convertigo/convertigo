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

import java.text.SimpleDateFormat;
import java.util.Date;

import jakarta.servlet.http.HttpServletRequest;

import org.quartz.CronExpression;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import com.twinsoft.convertigo.beans.scheduler.AbstractSchedule;
import com.twinsoft.convertigo.beans.scheduler.ScheduleRunNow;
import com.twinsoft.convertigo.engine.AuthenticatedSessionManager.Role;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.admin.services.XmlService;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition;
import com.twinsoft.convertigo.engine.admin.services.at.ServiceParameterDefinition.Type;

@ServiceDefinition(
		name = "CronCalculator",
		roles = { Role.WEB_ADMIN, Role.SCHEDULER_CONFIG, Role.SCHEDULER_VIEW },
		parameters = {
				@ServiceParameterDefinition(
						name = "name",
						description = "the schedule name"
					),
				@ServiceParameterDefinition(
						name = "iteration",
						description = "the number of run times to compute",
						type = ServiceParameterDefinition.Type.INTEGER,
						required = true
					),
				@ServiceParameterDefinition(
						name = "input",
						description = "the cron expression, possibly between brackets",
						required = true
					)
		},
		returnValue = "the next run times",
		description = "Computes the next run times of a cron expression."
	)
public class CronCalculator extends XmlService {
	
	@Override
	protected void getServiceResult(HttpServletRequest request, Document document) throws Exception {
		if (request != null) {
			AbstractSchedule as = Engine.theApp.schedulerManager.getSchedulerXML().getSchedule(request.getParameter("name"));
			Element rootElement = document.getDocumentElement();
			Element cronsElement = document.createElement("crons");
			// Compute nextTime only if not type of ScheduleRunNow (info = RunNow)
			if (!(as instanceof ScheduleRunNow)) {
				int iteration = Integer.parseInt(request.getParameter("iteration"));
				
				String cronExpression = request.getParameter("input");
				cronExpression = cronExpression.replaceFirst("(?:.*)\\[(.*)\\]", "$1");
			
				long start = new Date().getTime();
				boolean bContinue = true;
				while (iteration-- > 0 && bContinue) {
					Date nextTime;
					String nDate;
					
					try {
						CronExpression exp = new CronExpression(cronExpression);
						nextTime = exp.getNextValidTimeAfter(new Date(start));
						if (nextTime != null) {
							start = nextTime.getTime() + 1;
							nDate = new SimpleDateFormat("dd/MM/yyyy HH:mm:ss").format(new Date(start));
		
							addNextTimeToCronsElement(document, cronsElement, nDate);
						} else {
							if (cronsElement.getChildNodes().getLength() == 0) {
								addNextTimeToCronsElement(document, cronsElement, "no future trigger");
							}
							bContinue = false;
						}
					} catch (Exception e) {
						addElementToCronsElement(document, cronsElement, "error", e.getClass() + ": " + e.getMessage());

						nDate = "";
						bContinue = false;
					}
				}
			} else {
				addNextTimeToCronsElement(document, cronsElement, "n/a");
			}
			rootElement.appendChild(cronsElement);
		}
	}
	
	private void addElementToCronsElement(Document document, Element cronsElement, String name, String textContent) {
		Element element = document.createElement(name);
		element.setTextContent(textContent);
		cronsElement.appendChild(element);
	}
	
	private void addNextTimeToCronsElement(Document document, Element cronsElement, String textContent) {
		addElementToCronsElement(document, cronsElement, "nextTime", textContent);
	}
}