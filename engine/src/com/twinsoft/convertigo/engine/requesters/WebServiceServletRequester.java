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

package com.twinsoft.convertigo.engine.requesters;

import java.io.UnsupportedEncodingException;
import java.util.Iterator;

import jakarta.servlet.http.HttpServletRequest;
import javax.xml.soap.SOAPBody;
import javax.xml.soap.SOAPElement;
import javax.xml.soap.SOAPEnvelope;
import javax.xml.soap.SOAPException;
import javax.xml.soap.SOAPMessage;
import javax.xml.soap.SOAPPart;

import org.w3c.dom.Document;

import com.twinsoft.convertigo.engine.ConvertigoError;
import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.enums.Parameter;
import com.twinsoft.convertigo.engine.servlets.WebServiceServlet;
import com.twinsoft.convertigo.engine.sessions.SessionStoreUnavailableException;
import com.twinsoft.convertigo.engine.translators.Translator;
import com.twinsoft.convertigo.engine.translators.WebServiceTranslator;
import com.twinsoft.convertigo.engine.util.SOAPUtils;

public class WebServiceServletRequester extends ServletRequester {
	private final java.util.Map<String, String> targetParameters = new java.util.HashMap<>();

	@Override
	protected String getTargetParameter(String name) {
		return targetParameters.containsKey(name) ? targetParameters.get(name) : super.getTargetParameter(name);
	}
	
	@Override
    public String getName() {
        return "WebServiceServletRequester";
    }
    
	@Override
	public Translator getTranslator() {
		return new WebServiceTranslator(this);
	}
	
	@Override
	public String getContextName() throws Exception {
 		Engine.logEngine.debug("[WebServiceServlet] Searching for context name");
 		
        HttpServletRequest request = (HttpServletRequest) inputData;

		SOAPMessage requestMessage = (SOAPMessage) request.getAttribute(WebServiceServlet.REQUEST_MESSAGE_ATTRIBUTE);
		SOAPPart sp = requestMessage.getSOAPPart();
		SOAPEnvelope se = sp.getEnvelope();
		SOAPBody sb = se.getBody();

		SOAPElement method, parameter;
		String contextName = "default";
		String parameterName, parameterValue;

		for (Iterator<?> iterator = sb.getChildElements();iterator.hasNext();) {
			Object element = iterator.next();
			if (element instanceof SOAPElement) {
				method = (SOAPElement) element;
				
				for (Iterator<?> iterator2 = method.getChildElements();iterator2.hasNext();) {
					element = iterator2.next();
					if (element instanceof SOAPElement) {
						parameter = (SOAPElement) element;
						parameterName = parameter.getElementName().getLocalName();
						boolean currentName = Parameter.Context.getName().equalsIgnoreCase(parameterName);
						if (currentName || "context".equalsIgnoreCase(parameterName)) {
							parameterValue = parameter.getTextContent();
							if (!parameterValue.isEmpty()) contextName = parameterValue;
							// __context takes precedence over the legacy context parameter.
							if (currentName) break;
						}
					}
				}
				break;
			}
		}

		if (contextName.equals("*")) contextName = "default*";
		
		return contextName;
	}
	
	/* (non-Javadoc)
	 * @see com.twinsoft.convertigo.engine.requesters.ServletRequester#initInternalVariables()
	 */
	@Override
	protected void initInternalVariables() throws EngineException {
		
		super.initInternalVariables();
		targetParameters.clear();
		
        HttpServletRequest request = (HttpServletRequest) inputData;

		SOAPMessage requestMessage = (SOAPMessage) request.getAttribute(WebServiceServlet.REQUEST_MESSAGE_ATTRIBUTE);

		try {
			SOAPPart sp = requestMessage.getSOAPPart();
			SOAPEnvelope se = sp.getEnvelope();
			SOAPBody sb = se.getBody();
	
			SOAPElement method;
			String methodName;
			int i;
			
			for (Iterator<?> iterator = sb.getChildElements();iterator.hasNext();) {
				Object element = iterator.next();
				if (element instanceof SOAPElement) {
					method = (SOAPElement) element;
					methodName = method.getElementName().getLocalName();
					i = methodName.indexOf("__");
					if (i == -1) {
						sequenceName = methodName;
						targetParameters.put(Parameter.Sequence.getName(), sequenceName);
					}
					else {
						connectorName = methodName.substring(0, i);
						targetParameters.put(Parameter.Sequence.getName(), null);
						targetParameters.put(Parameter.Connector.getName(), connectorName);
						targetParameters.put(Parameter.Transaction.getName(), methodName.substring(i + 2));
					}
					for (Iterator<?> parameters = method.getChildElements(); parameters.hasNext();) {
						if (parameters.next() instanceof SOAPElement parameter) {
							String name = parameter.getElementName().getLocalName();
							if (Parameter.Sequence.getName().equals(name) || Parameter.Connector.getName().equals(name)
									|| Parameter.Transaction.getName().equals(name)) {
								String value = parameter.getTextContent();
								if (!value.isEmpty()) {
									targetParameters.put(name, value);
								}
							}
						}
					}
				}
			}
		}
		catch (SOAPException e) {
			throw new EngineException("Unable to init internal variables",e);
		}
	
	}

	public void handleParameter(String parameterName, String parameterValue) {
		handleParameter(context, parameterName, parameterValue);
	}

	@Override
	public void setStyleSheet(Document document) {
		// Nothing to do		
	}

	@Override
    protected Object coreProcessRequest() throws Exception {
		Object result;
		
		try {
			if (!Engine.isSOA) {
				throw new EngineException("Web Services are not available with this version of Convertigo.");
			}
			
			// fire event for plugins
			Engine.theApp.pluginsManager.fireRequesterCoreProcessRequestStart(context, inputData);
			
			makeInputDocument();

            preGetDocument();
			Document document = getDocument();
            result = postGetDocument(document);
		}
		catch(Throwable e) {
			if (SessionStoreUnavailableException.isCause(e)) {
				throw e;
			}
			context.isErrorDocument = true;
			result = SOAPUtils.writeSoapFault(e, context.requestedObject != null ? context.requestedObject.getEncodingCharSet() : "UTF-8");
		}
		finally {
        	// fire event for plugins
        	Engine.theApp.pluginsManager.fireRequesterCoreProcessRequestEnd(context, inputData);
		}
		
		return result;
    }

	@Override
	public Object postGetDocument(Document document) throws Exception {
		ConvertigoError.cleanDocument(context.getXpathApi(), document);
		return document;
	}
	
	protected Object addStatisticsAsData(Object result) {
		try {
	        if (result != null && context.requestedObject.getAddStatistics()) { 
	                if (result instanceof SOAPMessage) { 
	                        context.statistics.printStatisticsSOAP((SOAPMessage) result); 
	                } 
	        }
		}
		catch (Exception e) {}
		return result; 
	} 
	
	protected Object addStatisticsAsText(String stats, Object result) throws UnsupportedEncodingException{ 
		return result; 
	} 
}
