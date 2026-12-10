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

package com.twinsoft.convertigo.engine.util;

import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.apache.commons.httpclient.HostConfiguration;
import org.apache.commons.httpclient.HttpClient;
import org.apache.commons.httpclient.HttpException;
import org.apache.commons.httpclient.HttpState;
import org.apache.commons.httpclient.HttpStatus;
import org.apache.commons.httpclient.methods.GetMethod;
import org.apache.commons.httpclient.methods.PostMethod;
import org.apache.commons.httpclient.methods.multipart.FilePart;
import org.apache.commons.httpclient.methods.multipart.MultipartRequestEntity;
import org.apache.commons.httpclient.methods.multipart.Part;
import org.apache.commons.httpclient.protocol.Protocol;
import org.apache.commons.httpclient.protocol.ProtocolSocketFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import com.twinsoft.convertigo.engine.Engine;
import com.twinsoft.convertigo.engine.EngineException;
import com.twinsoft.convertigo.engine.MySSLSocketFactory;

public class RemoteAdmin {
	static long deploymentPollMs = 2000;
	static long deploymentUnreachableMs = 180000;

	/** Told of the steps of {@link RemoteAdmin#deployArchive(File, boolean, DeploymentListener)}, on its thread. */
	public interface DeploymentListener {
		/** The archive is being sent to the server. */
		default void uploading() {}

		/**
		 * The server deploys the archive after the upload: the state of the deployment, one of
		 * {@link ProjectDeploymentJobs}, and the project being deployed, or null. Told at each change; an older
		 * server, that deploys the archive before answering, tells none.
		 */
		default void deploying(String state, String project) {}
	}

	private static final DeploymentListener NO_LISTENER = new DeploymentListener() {};

	private HostConfiguration hostConfiguration = null;

	private String serverBaseUrl;
	private boolean bHttps;
	private boolean bTrustAllCertificates;
	private HttpClient httpClient;
	private int serverPort = 0;
	private String host;
	private URL url;


	public RemoteAdmin(String serverBaseUrl, boolean bHttps, boolean bTrustAllCertificates) throws RemoteAdminException {
		this.serverBaseUrl = serverBaseUrl;
		this.bHttps = bHttps;
		this.bTrustAllCertificates = bTrustAllCertificates;
		this.httpClient = new HttpClient();

		try {
			url = new URI("http" + (bHttps ? "s" : "") + "://" + serverBaseUrl).toURL();
			this.serverPort = url.getPort();
			this.host = url.getHost();

			if (serverPort == -1) {
				if (bHttps) serverPort = 443;
				else serverPort = 80;
			}
		} catch (URISyntaxException e) {
			throw new RemoteAdminException(
					"The Convertigo server is not valid: " + serverBaseUrl + "\n"
							+ e.getMessage());
		} catch (MalformedURLException e) {
			throw new RemoteAdminException(
					"The Convertigo server is not valid: " + serverBaseUrl + "\n"
							+ e.getMessage());
		}
	}

	public void login(String username, String password)
			throws RemoteAdminException, EngineException {
		PostMethod loginMethod = null;

		try {
			String loginServiceURL = (bHttps ? "https" : "http") + "://"
					+ serverBaseUrl + "/admin/services/engine.Authenticate";

			Protocol myhttps = null;

			hostConfiguration = httpClient.getHostConfiguration();

			if (bHttps) {
				if (bTrustAllCertificates) {
					ProtocolSocketFactory socketFactory = MySSLSocketFactory.getSSLSocketFactory(null, null, null, null, true);
					myhttps = new Protocol("https", socketFactory, serverPort);
					Protocol.registerProtocol("https", myhttps);

					hostConfiguration.setHost(host, serverPort, myhttps);
				}
			}

			if (("").equals(username) || username == null) {
				throw new RemoteAdminException(
						"Unable to connect to the Convertigo server: \"Server administrator\" field is empty.");
			}
			if (("").equals(password) || password == null) {
				throw new RemoteAdminException(
						"Unable to connect to the Convertigo server: \"Password\" field is empty.");
			}


			URL url = new URI(loginServiceURL).toURL();

			HttpState httpState = new HttpState();
			httpClient.setState(httpState);
			// Proxy configuration
			Engine.theApp.proxyManager.setProxy(hostConfiguration, httpState, url);

			loginMethod = new PostMethod(loginServiceURL);
			loginMethod.addParameter("authType", "login");
			loginMethod.addParameter("authUserName", username);
			loginMethod.addParameter("authPassword", password);

			int returnCode = httpClient.executeMethod(loginMethod);
			String httpResponse = loginMethod.getResponseBodyAsString();

			if (returnCode == HttpStatus.SC_OK) {
				Document domResponse;
				try {
					DocumentBuilder parser = DocumentBuilderFactory
							.newInstance().newDocumentBuilder();
					domResponse = parser.parse(new InputSource(
							new StringReader(httpResponse)));
					domResponse.normalize();

					NodeList nodeList = domResponse
							.getElementsByTagName("error");

					if (nodeList.getLength() != 0) {
						throw new RemoteAdminException(
								"Unable to connect to the Convertigo server: wrong username or password.");
					}
				} catch (ParserConfigurationException e) {
					throw new RemoteAdminException(
							"Unable to parse the Convertigo server response: \n"
									+ e.getMessage() + ".\n"
									+ "Received response: " + httpResponse);
				} catch (IOException e) {
					throw new RemoteAdminException(
							"An unexpected error has occured during the Convertigo server login.\n"
									+ "(IOException) " + e.getMessage() + "\n"
									+ "Received response: " + httpResponse, e);
				} catch (SAXException e) {
					throw new RemoteAdminException(
							"Unable to parse the Convertigo server response: "
									+ e.getMessage() + ".\n"
									+ "Received response: " + httpResponse);
				}
			} else {
				decodeResponseError(httpResponse);
			}
		} catch (HttpException e) {
			throw new RemoteAdminException(
					"An unexpected error has occured during the Convertigo server login.\n"
							+ "Cause: " + e.getMessage(), e);
		} catch (URISyntaxException e) {
			throw new RemoteAdminException(
					"Unable to parse the URI: "
							+ e.getMessage());
		} catch (UnknownHostException e) {
			throw new RemoteAdminException(
					"Unable to find the Convertigo server (unknown host): "
							+ e.getMessage());
		} catch (IOException e) {
			String message = e.getMessage();

			if (message.indexOf("unable to find valid certification path") != -1) {
				throw new RemoteAdminException(
						"The SSL certificate of the Convertigo server is not trusted.\nPlease check the 'Trust all certificates' checkbox.");
			}
			else throw new RemoteAdminException(
					"Unable to reach the Convertigo server: \n"
							+ "(IOException) " + e.getMessage(), e);
		} finally {
			Protocol.unregisterProtocol("https");
			if (loginMethod != null)
				loginMethod.releaseConnection();
		}
	}

	public void deployArchive(File archiveFile, boolean bAssembleXsl) throws RemoteAdminException {
		deployArchive(archiveFile, bAssembleXsl, null);
	}

	public void deployArchive(File archiveFile, boolean bAssembleXsl, DeploymentListener listener) throws RemoteAdminException {
		if (listener == null) {
			listener = NO_LISTENER;
		}

		String deployServiceURL = (bHttps ? "https" : "http") + "://"
				+ serverBaseUrl
				+ "/admin/services/projects.Deploy?bAssembleXsl="
				+ bAssembleXsl + "&async=true";

		PostMethod deployMethod = null;
		Protocol myhttps = null;

		try {
			if (bHttps && bTrustAllCertificates) {	
				ProtocolSocketFactory socketFactory = MySSLSocketFactory.getSSLSocketFactory(null, null, null, null, true);
				myhttps = new Protocol("https", socketFactory, serverPort);
				Protocol.registerProtocol("https", myhttps);

				hostConfiguration = httpClient.getHostConfiguration();
				hostConfiguration.setHost(host, serverPort,myhttps);
				httpClient.setHostConfiguration(hostConfiguration);
			}

			deployMethod = new PostMethod(deployServiceURL);

			Part[] parts = { new FilePart(archiveFile.getName(), archiveFile) };
			deployMethod.setRequestEntity(new MultipartRequestEntity(parts, deployMethod.getParams()));

			listener.uploading();
			int returnCode = httpClient.executeMethod(deployMethod);
			String httpResponse = deployMethod.getResponseBodyAsString();

			if (returnCode == HttpStatus.SC_OK) {
				Document domResponse;
				try {
					DocumentBuilder parser = DocumentBuilderFactory
							.newInstance().newDocumentBuilder();
					domResponse = parser.parse(new InputSource(
							new StringReader(httpResponse)));
					domResponse.normalize();

					NodeList nodeList = domResponse
							.getElementsByTagName("error");

					if (nodeList.getLength() != 0) {
						Element errorNode = (Element) nodeList.item(0);

						Element errorMessage = (Element) errorNode
								.getElementsByTagName("message").item(0);

						Element exceptionName = (Element) errorNode
								.getElementsByTagName("exception").item(0);

						Element stackTrace = (Element) errorNode
								.getElementsByTagName("stacktrace").item(0);

						if (errorMessage != null) {
							throw new RemoteAdminException(
									errorMessage.getTextContent(),
									exceptionName.getTextContent(),
									stackTrace.getTextContent());
						}
						else {
							throw new RemoteAdminException(
									"An unexpected error has occured during the Convertigo project deployment: \n"
											+ "Body content: \n\n"
											+ XMLUtils
											.prettyPrintDOMWithEncoding(
													domResponse,
													"UTF-8"));
						}
					}

					// a server that deploys after the upload answers with the deployment to follow,
					// an older one has deployed the archive before answering
					Element deployment = (Element) domResponse.getElementsByTagName("deployment").item(0);
					if (deployment != null && !deployment.getAttribute("id").isEmpty()) {
						followDeployment(deployment, listener);
					}
				} catch (ParserConfigurationException e) {
					throw new RemoteAdminException(
							"Unable to parse the Convertigo server response: \n"
									+ e.getMessage() + ".\n"
									+ "Received response: " + httpResponse);
				} catch (IOException e) {
					throw new RemoteAdminException(
							"An unexpected error has occured during the Convertigo project deployment.\n"
									+ "(IOException) " + e.getMessage() + "\n"
									+ "Received response: " + httpResponse, e);
				} catch (SAXException e) {
					throw new RemoteAdminException(
							"Unable to parse the Convertigo server response: "
									+ e.getMessage() + ".\n"
									+ "Received response: " + httpResponse);
				}
			} else {
				decodeResponseError(httpResponse);
			}
		} catch (HttpException e) {
			throw new RemoteAdminException(
					"An unexpected error has occured during the Convertigo project deployment.\n"
							+ "Cause: " + e.getMessage(), e);
		} catch (IOException e) {
			throw new RemoteAdminException(
					"Unable to reach the Convertigo server: \n"
							+ "(IOException) " + e.getMessage(), e);
		} catch (RemoteAdminException e) {
			throw e;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new RemoteAdminException("The follow-up of the deployment has been interrupted, the deployment goes on on the server", e);
		} catch (Exception e) {
			throw new RemoteAdminException(
					"Unable to reach the Convertigo server: \n"
							+ "(Exception) " + e.getMessage(), e);
		} finally {
			Protocol.unregisterProtocol("https");
			if (deployMethod != null)
				deployMethod.releaseConnection();
		}
	}

	/**
	 * Polls the deployment started after the upload until it ends. A temporary failure to get its state (another
	 * instance restarting, a network cut, an error answer) is retried, the deployment goes on on the server
	 * meanwhile.
	 */
	private void followDeployment(Element deployment, DeploymentListener listener) throws Exception {
		String id = deployment.getAttribute("id");
		String statusServiceURL = (bHttps ? "https" : "http") + "://" + serverBaseUrl
				+ "/admin/services/projects.Deploy?status=" + URLEncoder.encode(id, StandardCharsets.UTF_8);
		Engine.logEngine.info("(RemoteAdmin) The archive is being deployed by the deployment " + id);
		long lastAnswer = System.currentTimeMillis();
		String told = tell(listener, deployment, null);
		while (!isDeploymentEnded(deployment.getAttribute("state"))) {
			Thread.sleep(deploymentPollMs);
			GetMethod statusMethod = new GetMethod(statusServiceURL);
			try {
				int returnCode = httpClient.executeMethod(statusMethod);
				String httpResponse = statusMethod.getResponseBodyAsString();
				if (returnCode != HttpStatus.SC_OK) {
					throw new IOException("HTTP " + returnCode);
				}
				Document domResponse = DocumentBuilderFactory.newInstance().newDocumentBuilder()
						.parse(new InputSource(new StringReader(httpResponse)));
				Element current = (Element) domResponse.getElementsByTagName("deployment").item(0);
				if (current == null || !id.equals(current.getAttribute("id"))) {
					decodeResponseError(httpResponse);
					throw new IOException("Unexpected answer: " + httpResponse);
				}
				deployment = current;
				lastAnswer = System.currentTimeMillis();
				told = tell(listener, deployment, told);
			} catch (IOException | SAXException | RemoteAdminException e) {
				if (System.currentTimeMillis() - lastAnswer > deploymentUnreachableMs) {
					throw new RemoteAdminException("Unable to get the state of the deployment " + id
							+ " on the Convertigo server: \n" + e.getMessage(), e);
				}
				Engine.logEngine.debug("(RemoteAdmin) Unable to get the state of the deployment " + id + ", retrying: " + e.getMessage());
			} finally {
				statusMethod.releaseConnection();
			}
		}
		if (!ProjectDeploymentJobs.SUCCEEDED.equals(deployment.getAttribute("state"))) {
			StringBuilder message = new StringBuilder("The deployment " + id + " has " + deployment.getAttribute("state"));
			if (!deployment.getAttribute("reason").isEmpty()) {
				message.append(": ").append(deployment.getAttribute("reason"));
			}
			NodeList projects = deployment.getElementsByTagName("project");
			for (int i = 0; i < projects.getLength(); i++) {
				Element project = (Element) projects.item(i);
				message.append("\n- ").append(project.getAttribute("name")).append(": ").append(project.getAttribute("status"));
				if (!project.getAttribute("detail").isEmpty()) {
					message.append(" (").append(project.getAttribute("detail")).append(")");
				}
			}
			throw new RemoteAdminException(message.toString());
		}
		Engine.logEngine.info("(RemoteAdmin) The deployment " + id + " has succeeded");
	}

	/** Tells the state of the deployment and its project being deployed, unless already told; returns what is told. */
	private static String tell(DeploymentListener listener, Element deployment, String told) {
		String state = deployment.getAttribute("state");
		String project = null;
		NodeList projects = deployment.getElementsByTagName("project");
		for (int i = 0; i < projects.getLength() && project == null; i++) {
			Element element = (Element) projects.item(i);
			String status = element.getAttribute("status");
			if ("installing".equals(status) || "loading".equals(status)) {
				project = element.getAttribute("name");
			}
		}
		String step = state + "\n" + project;
		if (!step.equals(told)) {
			listener.deploying(state, project);
		}
		return step;
	}

	private static boolean isDeploymentEnded(String state) {
		return ProjectDeploymentJobs.SUCCEEDED.equals(state) || ProjectDeploymentJobs.FAILED.equals(state)
				|| ProjectDeploymentJobs.INTERRUPTED.equals(state);
	}

	private void decodeResponseError(String httpResponse) throws RemoteAdminException {
		Document domResponse;
		try {
			DocumentBuilder parser = DocumentBuilderFactory
					.newInstance().newDocumentBuilder();
			domResponse = parser.parse(new InputSource(
					new StringReader(httpResponse)));
			domResponse.normalize();

			NodeList nodeList = domResponse
					.getElementsByTagName("error");

			if (nodeList.getLength() != 0) {
				Element errorNode = (Element) nodeList.item(0);

				Element errorMessage = (Element) errorNode
						.getElementsByTagName("message").item(0);

				Element exceptionName = (Element) errorNode
						.getElementsByTagName("exception").item(0);

				Element stackTrace = (Element) errorNode
						.getElementsByTagName("stacktrace").item(0);

				throw new RemoteAdminException(
						errorMessage.getTextContent(),
						exceptionName == null ? "" : exceptionName.getTextContent(),
								stackTrace == null ? "" : stackTrace.getTextContent());
			}		
		} catch (ParserConfigurationException e) {
			throw new RemoteAdminException(
					"Unable to parse the Convertigo server response: \n"
							+ e.getMessage() + ".\n"
							+ "Received response: " + httpResponse);
		} catch (IOException e) {
			throw new RemoteAdminException(
					"An unexpected error has occured during the Convertigo project deployment.\n"
							+ "(IOException) " + e.getMessage() + "\n"
							+ "Received response: " + httpResponse, e);
		} catch (SAXException e) {
			throw new RemoteAdminException(
					"Unable to parse the Convertigo server response: "
							+ e.getMessage() + ".\n"
							+ "Received response: " + httpResponse);
		}
	}
}