# The image of the data collector server, in three variants. It is made of what Maven has built, so build the reactor
# first; the context is this directory:
#
#   ./mvnw package -DskipTests
#   docker build -t data-collector data-collector-server                                 # the regular image, with a shell
#   docker build -t data-collector:distroless --target distroless data-collector-server
#   docker build -t data-collector:debug --target debug data-collector-server
#
# The regular image (the last stage, built when no target is named) has a shell and the small tools of busybox, for
# looking around in a running container. The distroless image has no program but java, for production, and above all
# where no shell is ever used. The debug image is the regular one with the tools of the JDK for diagnostics: remote
# JMX, a remote debugger, jcmd, jstack, jmap, jstat, jhsdb, JFR and heap dumps. None of them is on: they are turned on
# with JAVA_TOOL_OPTIONS. All three hold the same server and the same configuration.
#
# The server listens on 9990 (9992 is for JMX, when it is turned on). It reads /conf/application.properties, the
# certificates in /certs, and writes rawdata under /rawdata with the filesystem provider. Options of the JVM, system
# properties (-Dhttp.proxyHost=..., -Dlog4j2.configurationFile=...) included, are given in JAVA_TOOL_OPTIONS.
#
# The server cannot change what it runs: everything under /opt/dc, its working directory, belongs to root and only
# root can write it (directories 755, files 644). What the server writes goes to its data directory, /var/lib/dc, also
# its home: the integrity check indexes and the store of host state (lmdb), the log file (LOG4J_FILE) and a rawdata
# dump (storage). That directory and /rawdata belong to 10001:0 and the group can write them, so any --user in group 0
# can run the server. Writing a file named by a relative path fails: give a heap dump or a flight recording a path under
# /var/lib/dc or /tmp.
#
# The image has a second command, which checks specification files as PUT /tasks would and runs nothing: no server, no
# configuration, no port, no topic. Its arguments are in /opt/dc/check.args, and it is called with java, so that it
# works in the distroless image too, which has no shell:
#
#   docker run --rm --volume "$PWD/spec.dc:/spec.dc:ro" --entrypoint java data-collector @/opt/dc/check.args /spec.dc
#
# It prints its result on standard output and logs warnings and errors only, on standard error, whatever log4j2
# configuration JAVA_TOOL_OPTIONS names.
#
# The image has a third command, which drafts a specification from an API document (an OData $metadata, an OpenAPI
# document, JSON or YAML) for a person to review, and runs nothing either. Its arguments are in /opt/dc/draft.args. It
# reads the document with a reader of its format, which the image ships (odata, openapi; docs/user/drafts.md):
#
#   docker run --rm --volume "$PWD/metadata.xml:/document:ro" \
#     --entrypoint java data-collector @/opt/dc/draft.args /document --resource /users --id USERS
#
# The image ships every plug-in of the repository: the content stores rawdata and discarding, the query language css, the
# fetcher browser, the connector sharepoint, the store of host state postgres and the readers odata and openapi, each a
# runtime dependency of the server on its module path. discarding, postgres and sharepoint do nothing until an operator
# or a specification names them. Plug-ins of others are added without building an image: each folder of /opt/dc/plugins
# is one, its jar and its libraries, and the server, the check and the draft load them at start
# (docs/user/operations.md). The folder is there, empty; mount plug-ins on it, or COPY them in an image of your own.
# A plug-in is code with the server's rights. The image's own configuration (/opt/dc/application-defaults.properties)
# names the folder.
#
# The JDK is 27, the baseline of dc (see .claude/CLAUDE.md), and is raised by hand. java runs with JDK 27's preview
# features on (--enable-preview, first in java.args and check.args): dc uses structured concurrency. java gives the
# secrets client native access (--enable-native-access=io.descoped.safe, in java.args and check.args): it keeps
# secret values in guarded native memory, and refuses to start without it. The bases are Google's distroless images of
# Debian 13 (glibc, which the native libraries of jffi and lmdbjava need; CA certificates, time zones) with OpenSSL 3
# (libssl.so.3, libcrypto.so.3), through which the Google Secret Manager and AWS Secrets Manager providers of the
# secrets client speak TLS and sign: the base images, not the nossl ones. Every image the build starts from is named
# by its digest, so a build of the same commit starts from the same images; Renovate moves the digests.
#
# The secrets client locks its memory (mlock). A container whose locked-memory limit is too small for it fails with
# "Cannot lock": raise the limit (docker run --ulimit memlock=...), or give guarded memory safe.memory.lock=preferred
# (data.collector.content.rawdata.encryption.safe.memory.lock, data.collector.ssl-bundle.safe.memory.lock), which accepts swap.

# No shell, no package manager, no program; OpenSSL 3's libraries.
FROM gcr.io/distroless/base-debian13:latest@sha256:c2a088eab6618548f6f9077d9db72fe5a8ddc4829e20c7d4a93d1e1bd3105cec AS base-distroless

# The same, with busybox in /busybox: sh, wget, ls, ps, top, vi, ...
FROM gcr.io/distroless/base-debian13:debug@sha256:e7ac1ba6a544da5eb3086891db084c95d424eba721bbd6ca5d003be86e207d1c AS base-shell

# The server's jars, split into a module path and a class path the way Maven Surefire runs the tests, and the Java
# runtimes. jdeps finds the modules of the JDK that dc and its libraries use, in the classes of every jar taken out
# into one directory (jdeps cannot resolve the jars as modules: some have no valid module name, some require a module
# statically that is not there), and the modules of the module path require more (methanol jdk.httpserver), which
# their descriptors name; jlink links them all. Modules are added that no class names: jdk.charsets (character sets a
# source may name that java.base lacks) and jdk.localedata; the debug runtime also has java.instrument, for a
# diagnostic agent given with JAVA_TOOL_OPTIONS. Both runtimes also hold the modules a plug-in may need, whether dc uses
# them or not (the API's PluginLoader.JDK_MODULES is their one list, which RuntimeModulesTest holds the plugins list
# below to, and docs/developer/sdk.md lists them), and java resolves every module of the runtime (--add-modules ALL-SYSTEM, in
# java.args and check.args), so a plug-in can require any of them. /jre, of the regular and the distroless image, has no debug information, and of the
# archives of classes (CDS) that jlink writes only the one of the default settings of the JVM. /jre-debug, of the debug image, keeps the debug information and has the
# modules of diagnostics.
# Temurin 27 is built on Ubuntu 26.04 (resolute) only; the runtime that jlink makes from it does not depend on the
# Ubuntu of this stage.
FROM eclipse-temurin:27.0.1.1_4-jdk-resolute@sha256:3240edc68020ae7017f807988f1cae752b5d083879a351c1f28dc6b270a084a2 AS runtime

COPY target/dependency/ /dc/lib/
COPY target/data-collector-*.jar /dc/lib/
COPY docker/SplitModulePath.java docker/java.args docker/check.args docker/draft.args /build/

# jdeps writes its warnings before the list of modules, its last line. pipefail and the test make a failure of jdeps
# stop the build with its own message.
# java.args allows what lmdbjava's libraries do and JDK 27 warns about: jffi (class path) loads its native library,
# and lmdbjava calls sun.misc.Unsafe's memory-access methods.
# check.args and draft.args have the server's module path, class path and modules, so the check and the draft resolve
# the same module graph as the server, and each runs its main class. It leaves out what only the server's run needs: what lmdbjava's libraries
# are allowed (the check never loads them), core's access to the class path, and the attach listener for jcmd.
SHELL ["/bin/bash", "-c"]
RUN set -o pipefail \
    && mkdir /classes \
    && (cd /classes && for jar in /dc/lib/*.jar; do jar xf "${jar}"; done) \
    && find /classes -name module-info.class -delete \
    && rm -rf /classes/META-INF \
    && modules="$(jdeps --ignore-missing-deps --print-module-deps /classes | tail -n 1)" \
    && rm -rf /classes \
    && echo "jdeps: ${modules}" \
    && [ -n "${modules}" ] \
    && java /build/SplitModulePath.java /dc/lib /dc/classpath io.descoped.dc.server \
    && cp /build/java.args /build/check.args /build/draft.args /dc/ \
    && jdk="$(java --list-modules | sed 's/@.*//')" \
    && required="$(for jar in /dc/lib/*.jar; do jar --describe-module --file "${jar}"; done \
            | awk '$1 == "requires" {print $2}' | sort -u | command grep -x -F "${jdk}" | paste -s -d, -)" \
    && echo "required by the module path: ${required}" \
    && plugins="java.logging,java.management,java.naming,java.net.http,java.security.jgss,java.security.sasl" \
    && plugins="${plugins},java.sql,java.transaction.xa,java.xml,java.xml.crypto" \
    && plugins="${plugins},jdk.crypto.cryptoki,jdk.crypto.ec,jdk.unsupported" \
    && modules="${modules},${required},${plugins}" \
    && jlink --add-modules "${modules},jdk.charsets,jdk.localedata" \
            --strip-debug --no-man-pages --no-header-files --generate-cds-archive --output /jre \
    && rm -f /jre/lib/server/classes_no*.jsa \
    && /jre/bin/java -Xshare:on --list-modules > /dev/null \
    && jlink --add-modules "${modules},java.instrument,jdk.charsets,jdk.localedata,java.management.rmi,jdk.attach,jdk.hotspot.agent,jdk.jcmd,jdk.jdi,jdk.jdwp.agent,jdk.jfr,jdk.jstatd,jdk.management,jdk.management.agent,jdk.management.jfr" \
            --no-man-pages --no-header-files --generate-cds-archive --output /jre-debug \
    && rm -f /jre-debug/lib/server/classes_no*.jsa \
    && /jre-debug/bin/jcmd -h > /dev/null

# The users of the bases, and dc (10001), without a password and with no shell to log in to: the bases have no
# adduser. The two bases have the same users. The server's home, its data directory, and /rawdata belong to dc and are
# writable by the group root too, so any --user with group 0 works. What goes under /opt/dc is made readable by all and
# writable by its owner, root, alone.
COPY --from=base-distroless /etc/passwd /etc/group /users/
RUN echo 'dc:x:10001:10001:dc:/var/lib/dc:/sbin/nologin' >> /users/passwd \
    && echo 'dc:x:10001:' >> /users/group \
    && mkdir -p /dirs/rawdata /dirs/conf /dirs/certs /dirs/var/lib/dc /dc/plugins \
    && chown 10001:0 /dirs/rawdata /dirs/conf /dirs/certs /dirs/var/lib/dc \
    && chmod 775 /dirs/rawdata /dirs/var/lib/dc \
    && find /dc -type d -exec chmod 755 {} + \
    && find /dc -type f -exec chmod 644 {} +

# dc: the jars, the arguments of java (of the server, the check and the draft), the logstash configuration of log4j2, the
# image's defaults, the empty folder of the plug-ins and the users; and the directories the server writes. All of
# /opt/dc belongs to root.
FROM scratch AS app

COPY --from=runtime /users/passwd /users/group /etc/
COPY --from=runtime --chown=0:0 /dc/ /opt/dc/
COPY --chown=0:0 --chmod=644 target/classes/log4j2-logstash.xml docker/application-defaults.properties /opt/dc/
# with the owners given above: --chown would give the parents it makes (/var, /var/lib) to dc too
COPY --from=runtime /dirs/ /

# The three images. They differ in their base and their runtime; the rest is the same in each, and is kept the same.
#
# java is the process of the container, so that the signal that stops the container reaches it.

FROM base-distroless AS distroless

ENV JAVA_HOME=/opt/java
ENV PATH="${JAVA_HOME}/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
ENV DC_HOME=/opt/dc
ENV HOME=/var/lib/dc
ENV LOG4J_FILE=/var/lib/dc/application.log
COPY --from=runtime /jre ${JAVA_HOME}
COPY --from=app / /
WORKDIR /opt/dc
USER 10001
VOLUME ["/conf", "/certs"]
EXPOSE 9990 9992
ENTRYPOINT ["java", "@/opt/dc/java.args"]

FROM base-shell AS debug

ENV JAVA_HOME=/opt/java
ENV PATH="${JAVA_HOME}/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/busybox"
ENV DC_HOME=/opt/dc
ENV HOME=/var/lib/dc
ENV LOG4J_FILE=/var/lib/dc/application.log
COPY --from=runtime /jre-debug ${JAVA_HOME}
COPY --from=app / /
WORKDIR /opt/dc
USER 10001
VOLUME ["/conf", "/certs"]
EXPOSE 9990 9992
ENTRYPOINT ["java", "@/opt/dc/java.args"]

FROM base-shell AS regular

ENV JAVA_HOME=/opt/java
ENV PATH="${JAVA_HOME}/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/busybox"
ENV DC_HOME=/opt/dc
ENV HOME=/var/lib/dc
ENV LOG4J_FILE=/var/lib/dc/application.log
COPY --from=runtime /jre ${JAVA_HOME}
COPY --from=app / /
WORKDIR /opt/dc
USER 10001
VOLUME ["/conf", "/certs"]
EXPOSE 9990 9992
ENTRYPOINT ["java", "@/opt/dc/java.args"]
