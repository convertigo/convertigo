# Copyright (c) 2001-2026 Convertigo SA.
# Source file for docker/*/Dockerfile, regenerated with ./gradlew generateDockerfile.
#
# This program is free software; you can redistribute it and/or
# modify it under the terms of the GNU Affero General Public License
# as published by the Free Software Foundation; either version 3
# of the License, or (at your option) any later version.

# This program is distributed in the hope that it will be useful,
# but WITHOUT ANY WARRANTY; without even the implied warranty of
# MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
# GNU General Public License for more details.

# You should have received a copy of the GNU General Public License
# along with this program; if not, see<http://www.gnu.org/licenses/>.

FROM tomcat:11-jdk25-temurin-noble

## force SWT to use GTK2 instead of GTK3 (no Xulrunner support)
ENV SWT_GTK3=0

ENV CATALINA_HOME=/usr/local/tomcat
RUN mkdir -p "$CATALINA_HOME"
WORKDIR $CATALINA_HOME

RUN apt-get update -y \
  && apt-get install -y --no-install-recommends \
    ca-certificates \
    curl \
    dirmngr \
    gnupg \
    libatomic1 \
    sudo \
    tini \
    unzip \
  && apt-get remove -y --purge libfreetype6 \
  && apt-get autoremove -y \
  && rm -rf /var/lib/apt/lists/*

%BEGIN%

## create a 'convertigo' user and fix some rights

RUN groupmod -n convertigo ubuntu \
  && usermod -l convertigo -d /home/convertigo -m ubuntu \
  && mkdir -p /workspace \
  && chown -R 1000:1000 /workspace \
  && chmod -R 777 /workspace \
  && echo "convertigo ALL=(ALL) NOPASSWD: ALL" > /etc/sudoers.d/convertigo \
  && chmod 0440 /etc/sudoers.d/convertigo

## disable unused AJP and Jasper features
## change HTTP port the historic Convertigo port 28080

RUN sed -i.bak \
        -e '/protocol="AJP/d' \
        -e '/JasperListener/d' \
        -e 's,VersionLoggerListener" />,VersionLoggerListener" logArgs="false" />,' \
        -e 's/port="8080"/port="28080" maxThreads="64000" relaxedQueryChars="{}[]|" relaxedPathChars="[]" encodedSolidusHandling="decode" allowBackslash="true"/' \
        -e 's,</Host>,  <Valve className="org.apache.catalina.valves.RemoteIpValve" />\n\
        <Valve className="org.apache.catalina.valves.ErrorReportValve" \
 errorCode.404="webapps/convertigo/404.html"\
 errorCode.0="webapps/convertigo/error.html"\
 showReport="false" showServerInfo="false" />\n\
      </Host>,' \
        -e 's,</Service>,<!--SSL<Connector port="28443" protocol="org.apache.coyote.http11.Http11NioProtocol" SSLEnabled="true" maxThreads="64000" relaxedQueryChars="{}[]|" relaxedPathChars="[]" encodedSolidusHandling="decode" allowBackslash="true">\n\
      <UpgradeProtocol className="org.apache.coyote.http2.Http2Protocol" />\n\
      <SSLHostConfig>\n\
        <Certificate certificateKeyFile="/certs/key.pem"\n\
                     certificateFile="/certs/cert.pem"\n\
                     certificateChainFile="/certs/chain.pem"\n\
                     type="RSA" />\n\
      </SSLHostConfig>\n\
    </Connector>SSL-->\n  </Service>,' \
        conf/server.xml \
    && sed -i.bak \
        -e 's,<Context>,<Context sessionCookiePath="/">,' \
        -e 's,</Context>,<Manager pathname="" /><CookieProcessor sameSiteCookies="unset" /></Context>,' \
        conf/context.xml \
    && rm -rf webapps/* bin/*.bat conf/server.xml.bak /tmp/* \
    && mkdir webapps/ROOT \
    && chown -R convertigo:convertigo conf temp work logs \
    && chmod -w conf/* \
    && chmod 777 conf/context.xml conf/server.xml

ENV CONVERTIGO_VERSION=%VERSION%

ENV CONVERTIGO_WAR_URL=https://github.com/convertigo/convertigo/releases/download/$CONVERTIGO_VERSION/convertigo-$CONVERTIGO_VERSION.war

ENV CONVERTIGO_GPG_KEYS=6A7779BB78FE368DF74B708FD4DA8FBEB64BF75F


## download and extract the convertigo webapps
## and remove unnecessary components for the mbaas version

RUN export GNUPGHOME="$(mktemp -d)" \
    && ( gpg --batch --keyserver keyserver.ubuntu.com --recv-keys "$CONVERTIGO_GPG_KEYS" \
    || gpg --batch --keyserver keyserver.pgp.com --recv-keys "$CONVERTIGO_GPG_KEYS" ) \
    && curl -fSL -o /tmp/convertigo.war $CONVERTIGO_WAR_URL \
    && curl -fSL -o /tmp/convertigo.war.asc $CONVERTIGO_WAR_URL.asc \
    && gpg --batch --verify /tmp/convertigo.war.asc /tmp/convertigo.war \
    && mkdir -p webapps/ROOT webapps/convertigo \
    && mkdir /certs && chmod 777 /certs \
    && (cd webapps/convertigo \
        && unzip -q /tmp/convertigo.war \
        && chmod 777 WEB-INF/web.xml WEB-INF/lib WEB-INF/classes \
        && chmod -R a+rX WEB-INF/lib WEB-INF/classes \
        && rm -rf /tmp/*)

## Node.js is not included by default, as with the portable WAR: the engine downloads a complete Node.js runtime,
## with npm, the first time it needs one. To include the default runtime for the image's architecture again, set
## CONVERTIGO_NODE_RUNTIME=true below and run ./gradlew generateDockerfile, or build with
## --build-arg CONVERTIGO_NODE_RUNTIME=true.
ARG CONVERTIGO_NODE_RUNTIME=false
COPY ./third-party-notices.txt /tmp/third-party-notices.txt
RUN set -eu; \
    if [ "$CONVERTIGO_NODE_RUNTIME" != true ]; then rm /tmp/third-party-notices.txt; exit 0; fi; \
    case "$(dpkg --print-architecture)" in amd64) node_arch=x64 ;; arm64) node_arch=arm64 ;; *) exit 1 ;; esac; \
    node_version=%NODE_VERSION%; \
    node_archive="node-${node_version}-linux-${node_arch}.tar.gz"; \
    cd /tmp; \
    curl -fsSLO "https://nodejs.org/dist/${node_version}/${node_archive}"; \
    curl -fsSLO "https://nodejs.org/dist/${node_version}/SHASUMS256.txt"; \
    awk -v archive="$node_archive" '$2 == archive { print; found=1 } END { if (!found) exit 1 }' SHASUMS256.txt > node.sha256; \
    sha256sum -c node.sha256; \
    node_dir="$CATALINA_HOME/webapps/convertigo/WEB-INF/node"; \
    mkdir -p "$node_dir"; \
    tar -xzf "$node_archive" --strip-components=1 -C "$node_dir"; \
    test -s "$node_dir/LICENSE"; \
    test "$("$node_dir/bin/node" --version)" = "$node_version"; \
    printf '%s\n' "$node_version" > "$node_dir/.convertigo-node-version"; \
    mkdir "$node_dir/legal"; \
    mv /tmp/third-party-notices.txt "$node_dir/legal/third-party-notices.txt"; \
    rm "$node_archive" SHASUMS256.txt node.sha256

## copy the ROOT index that redirect to the 'convertigo' webapp

COPY ./root-index.html webapps/ROOT/index.html
COPY ./docker-entrypoint.sh /


WORKDIR /workspace
VOLUME ["/workspace"]
EXPOSE 28080


ENTRYPOINT ["tini", "--", "/docker-entrypoint.sh"]
CMD ["convertigo"]
