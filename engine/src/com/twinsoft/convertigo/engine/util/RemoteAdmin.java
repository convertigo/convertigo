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
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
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
	static long cancelCheckMs = 200;
	/** How long the answer to a request for the state of a deployment is waited for. */
	static int deploymentStateTimeoutMs = 30000;

	static final String UPLOAD_CANCELED = "The deployment has been canceled during the upload of the archive, the server deploys nothing";
	static final String FOLLOW_UP_CANCELED = "The follow-up of the deployment has been canceled, the deployment goes on on the server";

	/** Told of the steps of {@link RemoteAdmin#deployArchive(File, boolean, DeploymentListener)}, on its thread. */
	public interface DeploymentListener {
		/** The archive is being sent to the server. */
		default void uploading() {}

		/**
		 * The server deploys the archive after the upload: the state of the deployment, one of
		 * {@link ProjectDeploymentJobs}, and the project being deployed, or null. Told at each change, again with
		 * the same ones when only the number of deployed projects changes; an older server, that deploys the archive
		 * before answering, tells none.
		 */
		default void deploying(String state, String project) {}

		/**
		 * As {@link #deploying(String, String)}, with the projects of the archive the server has deployed, out of
		 * all its projects, 0 when the server has not listed them yet. Told at each change, the number of deployed
		 * projects included.
		 */
		default void deploying(String state, String project, int deployed, int projects) {
			deploying(state, project);
		}

		/**
		 * Asked while the archive is sent and during the follow-up. Until the server has the whole archive, a cancel
		 * aborts the upload and the server deploys nothing; then, as the server cannot stop a deployment, it ends
		 * its follow-up and the deployment goes on on the server.
		 */
		default boolean isCanceled() {
			return false;
		}
	}

	/** A deployment stopped by the cancel of its listener. */
	private static final class DeploymentCanceledException extends RemoteAdminException {
		private static final long serialVersionUID = 1L;

		private DeploymentCanceledException(String message) {
			super(message);
		}
	}

	/** Whether a failure of {@link #deployArchive(File, boolean, DeploymentListener)} is the cancel of its listener. */
	public static boolean isCanceled(Throwable failure) {
		return failure instanceof DeploymentCanceledException;
	}

	/**
	 * The step of a deployment in words, as the Studios tell it: its state, one of {@link ProjectDeploymentJobs},
	 * the project being deployed or null, and the deployed projects out of all the projects of the archive.
	 */
	public static String describeDeployment(String state, String project, int deployed, int projects) {
		switch (state) {
		case ProjectDeploymentJobs.PREPARING:
			return "Checking the archive on the Convertigo server\u2026";
		case ProjectDeploymentJobs.RUNNING: {
			String detail = projects > 0 ? deployed + " of " + projects + " project(s) deployed" : "";
			if (project != null) {
				detail += (detail.isEmpty() ? "" : ", ") + project + " in progress";
			}
			return "Deploying on the Convertigo server" + (detail.isEmpty() ? "" : ": " + detail) + "\u2026";
		}
		case ProjectDeploymentJobs.SUCCEEDED:
			return "Deployed on the Convertigo server";
		case ProjectDeploymentJobs.FAILED:
			return "The deployment has failed on the Convertigo server";
		case ProjectDeploymentJobs.INTERRUPTED:
			return "The deployment has been interrupted on the Convertigo server";
		default:
			return "Deployment on the Convertigo server: " + state;
		}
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

			PostMethod method = deployMethod = new PostMethod(deployServiceURL);
			DeploymentListener canceling = listener;

			// a cancel stops the archive on its way, the server gets it truncated and deploys nothing
			Part[] parts = { new FilePart(archiveFile.getName(), archiveFile) {
				@Override
				protected void sendData(OutputStream stream) throws IOException {
					super.sendData(new FilterOutputStream(stream) {
						@Override
						public void write(byte[] bytes, int offset, int length) throws IOException {
							if (canceling.isCanceled()) {
								// no new attempt to send it
								method.abort();
								throw new IOException(UPLOAD_CANCELED);
							}
							out.write(bytes, offset, length);
						}
					});
				}
			} };
			deployMethod.setRequestEntity(new MultipartRequestEntity(parts, deployMethod.getParams()));

			listener.uploading();
			int returnCode;
			try {
				returnCode = httpClient.executeMethod(deployMethod);
			} catch (IOException | RuntimeException e) {
				if (deployMethod.isAborted()) {
					throw new DeploymentCanceledException(UPLOAD_CANCELED);
				}
				throw e;
			}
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

	/** Waits before the next state of the deployment, unless its follow-up is canceled meanwhile. */
	private static void pause(DeploymentListener listener) throws InterruptedException, RemoteAdminException {
		long end = System.currentTimeMillis() + deploymentPollMs;
		for (long left = deploymentPollMs; left > 0; left = end - System.currentTimeMillis()) {
			if (listener.isCanceled()) {
				throw new DeploymentCanceledException(FOLLOW_UP_CANCELED);
			}
			Thread.sleep(Math.min(left, cancelCheckMs));
		}
		if (listener.isCanceled()) {
			throw new DeploymentCanceledException(FOLLOW_UP_CANCELED);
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
			pause(listener);
			GetMethod statusMethod = new GetMethod(statusServiceURL);
			// a server that no longer answers must not hold the follow-up, nor its cancellation: it is a temporary
			// failure as any other
			statusMethod.getParams().setSoTimeout(deploymentStateTimeoutMs);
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

	/**
	 * Tells the state of the deployment, its project being deployed and its deployed projects, unless already told;
	 * returns what is told.
	 */
	private static String tell(DeploymentListener listener, Element deployment, String told) {
		String state = deployment.getAttribute("state");
		String project = null;
		int deployed = 0;
		NodeList projects = deployment.getElementsByTagName("project");
		for (int i = 0; i < projects.getLength(); i++) {
			Element element = (Element) projects.item(i);
			String status = element.getAttribute("status");
			if (project == null && ("installing".equals(status) || "loading".equals(status))) {
				project = element.getAttribute("name");
			} else if ("deployed".equals(status)) {
				deployed++;
			}
		}
		String step = state + "\n" + project + "\n" + deployed + "/" + projects.getLength();
		if (!step.equals(told)) {
			listener.deploying(state, project, deployed, projects.getLength());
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