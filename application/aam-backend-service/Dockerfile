FROM gradle:9.9.4-jdk25-alpine AS BUILD
WORKDIR /opt/app
COPY . .
# With SENTRY_UPLOAD_SOURCES=true the sources of this build are bundled and uploaded, so Sentry
# shows the surrounding source code for our own stack trace frames (see the build workflow). That
# has to happen in this Gradle run: the bundle id is generated once per build and baked into the
# jar, so an upload from any other build would not match the shipped jar, and `installDist` alone
# does not pull the upload task in.
# The flag is a build arg rather than just "upload if a token is mounted", because secrets are
# deliberately not part of the layer cache key: a layer built without a token would otherwise be
# reused for a build that has one, shipping a jar whose bundle id was never uploaded. For the same
# reason asking for an upload without a usable token is an error rather than a quiet fallback - a
# missing upload should not pass unnoticed. Builds that don't ask for one (pull requests, forks)
# run the plain build, exactly as before.
ARG SENTRY_UPLOAD_SOURCES=false
RUN --mount=type=secret,id=sentry_auth_token \
    if [ "$SENTRY_UPLOAD_SOURCES" = "true" ]; then \
      if [ ! -s /run/secrets/sentry_auth_token ]; then \
        echo "SENTRY_UPLOAD_SOURCES=true but no sentry_auth_token secret is mounted" >&2; \
        exit 1; \
      fi; \
      SENTRY_AUTH_TOKEN="$(cat /run/secrets/sentry_auth_token)" \
        gradle installDist sentryUploadSourceBundleJava; \
    else \
      gradle installDist; \
    fi

# Pinned to a full JDK patch version on purpose. The floating "25-alpine" tag never changes,
# so Renovate had nothing to update and a JDK security fix produced no signal at all — the
# published release image would keep the old runtime until someone happened to cut a release.
# The alpine base is left floating so OS patches still flow in on every build.
FROM amazoncorretto:25.0.5-alpine
WORKDIR /opt/app
COPY --from=BUILD /opt/app/build/install/aam-backend-service /opt/app
# The Keycloak client definitions that deployments import, so that every deployment reads the ones that
# match exactly the version it runs. The path is a contract with them (see keycloak/README.md). They are made
# readable for any user, because the image also runs as non-root and the files keep the mode they have
# in the checkout the image is built from.
COPY keycloak/ /opt/app/keycloak/
RUN chmod -R a+rX /opt/app/keycloak
# Consumed at runtime as sentry.release (see application.yaml) so error events are tagged with a
# version. Left empty rather than a placeholder like "unknown" when not passed at build time, so
# unrelated builds are not lumped together under one fake release.
ARG APPLICATION_VERSION=
ENV APPLICATION_VERSION=${APPLICATION_VERSION}
EXPOSE 8080
# Probes readiness ("started and serving") and deliberately not the aggregate /actuator/health: the
# aggregate includes CouchDB and SQS, and restarting the backend does not fix their outage. Liveness
# is not used because it is already UP before startup has finished. Port and context path follow the
# per-instance settings; the sed keeps a context path of "/" from producing "//actuator". An empty
# context path is the root path for Spring, so only an unset one falls back to /api ("-", not ":-").
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --start-interval=5s --retries=3 \
  CMD wget -q -O /dev/null "http://localhost:${SERVER_PORT:-8080}$(echo "${SERVER_SERVLET_CONTEXT_PATH-/api}" | sed 's:/*$::')/actuator/health/readiness" || exit 1
CMD ./bin/aam-backend-service
