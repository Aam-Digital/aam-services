## Overview

The aam-digital stack contains multiple services from different repositories wich are developed and maintained by
aam-digital.  
For some features, we also use third party solutions that are maintained from the respective development team.

### managed by aam-digital (public)

- *ndb-core*: main angular frontend application [GitHub](https://github.com/Aam-Digital/ndb-core)
- *replication-backend*: (optional) layer between frontend and the couchdb for handling document
  permissions [GitHub](https://github.com/Aam-Digital/replication-backend)
- *aam-backend-services*: (optional) main backend spring boot application, modulith
  architecture [GitHub](https://github.com/Aam-Digital/aam-services/tree/main/application/aam-backend-service)

---

### used by aam-digital stack, managed by third party

- *couchdb*: Seamless multi-master syncing database with an intuitive HTTP/JSON API, designed for
  reliability [GitHub](https://github.com/apache/couchdb)
- *postgresql*: PostgreSQL is an advanced object-relational database management
  system [GitHub](https://github.com/postgres/postgres). Used only as Keycloak's database;
  `aam-backend-service` keeps its own state in CouchDB.
- *keycloak*: Open Source Identity and Access Management For Modern Applications and
  Services [GitHub](https://github.com/keycloak/keycloak). This stack uses aam-digital's own
  `ghcr.io/aam-digital/keycloak-aam` build (private; bundles the provider plugins from Step 2.1
  below) rather than the public image.
- *carbone*: Fast, Simple and Powerful report generator in any format [GitHub](https://github.com/carboneio/carbone)
- *structured-query-server (sqs)*: (private; Accessible for aam-digital internals and contributors only)
An SQL query engine for CouchDB, letting you use SQL SELECT statements to extract
  information from a CouchDB
  database. [Homepage](https://neighbourhood.ie/products-and-services/structured-query-server)

---

### third party tools used for development (public)

- [maildev](https://github.com/maildev/maildev): Local SMTP server with web interface for testing during development.
- [caddy](https://github.com/caddyserver/caddy): Multi-platform HTTP/1-2-3 web server with automatic HTTPS.

-----

## Full local setup with Docker and docker-compose

All services run as docker containers, communicating over a dedicated docker network (`aam-digital`).
The steps below are a **one-time setup**; afterwards, starting the stack again is just
`docker compose up -d` from `docs/developer` — no need to repeat Steps 1-5.

### Step 1: start the local development stack

1. Create the docker network (once per machine):

   ```bash
   docker network create aam-digital
   ```

   > **macOS M4 bugfix:** Sequoia 15.2 on M4 chips hits [corretto-21#85](https://github.com/corretto/corretto-21/issues/85).
   > Add this to your `.env` (created in the next step) if you're on that combination:
   > ```env
   > JAVA_TOOL_OPTIONS="-XX:UseSVE=0"
   > ```
   >
   > **arm64 hosts (Apple Silicon, Windows/Linux on ARM):** the `carbone/carbone-ee` image is
   > `linux/amd64`-only and runs under emulation, which crashes on every PDF render
   > (`POST /render/{templateId}` hangs or returns empty; the frontend shows
   > "Generated 0 of N files."). There is no local fix — see
   > [arm64 Carbone workaround](#arm64-hosts-carbone-pdf-rendering-workaround) below if you need to
   > verify PDF rendering yourself; otherwise this is safe to ignore.

2. Log in to `ghcr.io` — the `keycloak` image (`ghcr.io/aam-digital/keycloak-aam`) is a private
   aam-digital image required to start the stack at all, so this step isn't optional. Create a
   [GitHub personal access token](https://github.com/settings/tokens) with the `read:packages`
   scope, then:

   ```shell
   echo "<your-github-pat>" | docker login ghcr.io -u <your-github-username> --password-stdin
   ```

   If you don't have access to aam-digital's private images, reach out to us.

3. Create a `.env` file by copying the example:

   ```shell
   # /aam-services/docs/developer
   cp .env.example .env
   ```

4. Start all services:

   ```shell
   # /aam-services/docs/developer
   docker compose up -d
   ```

   - If needed, switch the sqs image in `docker-compose.yml` from `aam-sqs-mac` to `aam-sqs-linux` for compatibility.
   - sqs is optional and also private — if you're logged in per Step 2 above it just works; otherwise
     disable this block in `docker-compose.yml` (unlike `keycloak`, the stack runs without it).

5. Test the running proxy: open [https://aam.localhost/hello](https://aam.localhost/hello) — you should see a
   welcome message. If you get a certificate warning, continue to Step 1b below first.

### Step 1b: trust the reverse-proxy certificate

The stack includes a caddy reverse-proxy on `https://aam.localhost/` with a self-signed certificate
that needs to be trusted manually, and uses two hostnames: `aam.localhost` and `keycloak.localhost`.

On macOS and on Linux with systemd-resolved, any `*.localhost` name already resolves to
`127.0.0.1` and you can skip the hosts-file part below. Everywhere else, add both to your
`/etc/hosts`:

```bash
sudo nano /etc/hosts
```

Add a line for each hostname:

```
127.0.0.1       localhost
127.0.0.1       aam.localhost
127.0.0.1       keycloak.localhost
```

#### add self-signed certificate

You can import the auto generated caddy certificate after the stack is started (step 3 above).

##### MacOS

1. Open Keychain Access (`Cmd` + `Space` and search for it)
2. Switch to System `Keychains` -> `System` -> `Certificates`  
   ![Keychain Access](../assets/keychain-access-1.png)
3. Drag and Drop the `./container-data/caddy-authorities/root.crt` into Keychain Access
4. Open certificate details by double-click the certificate
5. Trust the certificate for SSL by setting `Trust` -> `Secure Sockets Layer (SSL)` to `Always Trust`  
   ![Keychain Access](../assets/keychain-access-2.png)

##### Linux (debian/ubuntu)

Install the locally generated root CA certificate from `docs/developer/container-data/caddy-authorities/root.crt`
as [described here](https://documentation.ubuntu.com/server/how-to/security/install-a-root-ca-certificate-in-the-trust-store).

If your browser still does not recognize the certificates of aam.localhost connections you can add it manually in your
browser:

1. Copy the root certificate
2. Make it for non-root users

```shell
sudo cp container-data/caddy-authorities/root.crt aam.localhost.crt
sudo chown $USER:$USER aam.localhost.crt
```

3. In Chrome / Chromium: Open Settings > Privacy and security > Security > Manage certificates
4. In the "Authorities" tab, Import the certificate
   ![Chromium Import Certificate](../assets/certificate-import_linux-chromium.png)

##### Windows

    todo

##### link certificate to aam-backend-service

Only needed when running `aam-backend-service` **from source**, outside Docker — the
docker-compose setup already bind-mounts this certificate for you. See
["Running services locally instead of docker images"](#running-services-locally-instead-of-docker-images)
in Tips and tricks.

##### link certificate to replication-backend

When running the `replication-backend` locally (outside Docker), Node.js must trust the Caddy CA for HTTPS calls to `keycloak.localhost`.  
Set the `NODE_EXTRA_CA_CERTS` environment variable before starting the service:

```shell
export NODE_EXTRA_CA_CERTS=/absolute/path/to/aam-services/docs/developer/container-data/caddy-authorities/root.crt
```

The certificate file is created by Docker as root, so you may need to make it readable first:

```shell
sudo chmod 644 docs/developer/container-data/caddy-authorities/root.crt
```

### Step 2: Configure Keycloak

> The stack runs the Keycloak version pinned in `docker-compose.yml`. If you change it, note
> that the realm setup differs between versions and the public key
> (`REPLICATION_BACKEND_PUBLIC_KEY`) has to be updated in .env.

#### 2.1 Install the Keycloak provider plugins (not needed for the default image)

The `ghcr.io/aam-digital/keycloak-aam` image this stack uses by default already bundles the 4
plugins below — skip straight to [2.2](#22-import-the-realm-and-clients).

Only do this if you've swapped `docker-compose.yml` back to the plain upstream
`quay.io/keycloak/keycloak` image. In that case, do this **first**: the realm imported in the next
step wires these plugins into its browser authentication flow, so without them nobody can log
in — Keycloak fails the login with `Unable to find factory for AuthenticatorFactory: ...` and the
browser only shows a generic "Unexpected error when handling authentication request".

```bash
cd ./container-data/keycloak/providers # (create folder if necessary)
sudo wget https://github.com/aerogear/keycloak-metrics-spi/releases/download/6.0.0/keycloak-metrics-spi-6.0.0.jar && \
sudo wget https://github.com/wouterh-dev/keycloak-spi-trusted-device/releases/download/v0.0.1-22/keycloak-spi-trusted-device-0.0.1-22.jar && \
sudo wget https://static.aam-digital.net/keycloak-2fa-email-authenticator-1.0-SNAPSHOT.jar && \
sudo wget https://github.com/Aam-Digital/aam-services/releases/download/keycloak-third-party-authentication/v0.2.0/keycloak-third-party-authentication.jar
```

You'll also need to uncomment the `volumes:` block under the `keycloak` service in
`docker-compose.yml` to actually mount this folder. Keycloak only loads providers at startup, so
restart it afterwards:

```shell
docker compose restart keycloak
```

#### 2.2 Import the realm and clients

- Open the Keycloak Admin UI at [https://keycloak.localhost](https://keycloak.localhost) with the credentials defined in
  the docker-compose file.

- Create a new realm called **dummy-realm** by importing
  the realm configuration file [realm_config.json from the ndb-setup](https://github.com/Aam-Digital/ndb-setup/tree/master/keycloak).
- Under **Keycloak Realm > Clients
  ** ([https://keycloak.localhost/admin/master/console/#/dummy-realm/clients](https://keycloak.localhost/admin/master/console/#/dummy-realm/clients)),
  import the client configuration using [client_config.json from the ndb-setup](https://github.com/Aam-Digital/ndb-setup/tree/master/keycloak).
  Check under **Client scopes** of the `app` client that it has `kc-admin-api` as a **Default** scope: since
  Keycloak 26.8.2 the app's user account management only works with it (older copies of the file lack it).

#### 2.3 Create the `aam-backend` client

The imported files only create the public `app` client used by the frontend. Both
`replication-backend` and `aam-backend-service` additionally authenticate against the Keycloak
Admin API as a confidential client named `aam-backend` (see
`REPLICATION_BACKEND_KEYCLOAK_ADMIN_CLIENT_ID` and the `keycloak.client-id` setting). Its definition,
with the `realm-management` roles and the `roles` and `kc-admin-api` client scopes it needs, ships with `aam-backend-service` in
[`aam-backend-client.json`](../../application/aam-backend-service/keycloak/aam-backend-client.json). Import it
(the [README of the definitions](../../application/aam-backend-service/keycloak/README.md) lists the variables
and the other ways to import it):

- Fill in the placeholders of the file, with a secret of your choice, from the root of this repository:
  ```shell
  export AAM_BACKEND_REALM=dummy-realm AAM_BACKEND_CLIENT_SECRET=<secret>
  perl -pe 's/\$\(env:(\w+)\)/$ENV{$1} \/\/ die "undefined variable $1\n"/ge' \
    application/aam-backend-service/keycloak/aam-backend-client.json > /tmp/aam-backend-client.import.json
  ```
- In the **dummy-realm**, open **Realm settings > Action > Partial import**, select `/tmp/aam-backend-client.import.json`,
  choose the resources **Users** and **Clients**, and import it.
- Partial import skips the roles the client's tokens may carry: open **Clients > aam-backend > Client scopes >
  aam-backend-dedicated > Scope > Assign role**, filter by clients, and assign the `realm-management` roles
  `manage-clients`, `manage-realm`, `manage-users` and `view-users`. Without them its Admin API calls fail with 403.
- Copy the secret into `REPLICATION_BACKEND_KEYCLOAK_ADMIN_CLIENT_SECRET` in your `.env` (see Step 4).

`aam-backend-service` uses the `manage-clients` role of this client to create the client scopes its API modules
check, like `reporting_read` or `third_party_authentication`, on startup. It only does this when its `KEYCLOAK_*`
settings (with the same secret as `KEYCLOAK_CLIENTSECRET`) point at this Keycloak and it trusts the Keycloak
certificate; otherwise it logs a warning, and you create these client scopes by hand and assign them as
**Default** scopes to your API test clients.

If your local Keycloak ran a version before 26.8.2, Keycloak migrates its database on the first start of the new
image, but the existing `app` and `aam-backend` clients of **dummy-realm** don't get the `kc-admin-api` scope: Keycloak
26.8.2 rejects their Admin API calls with 401 without it. Add it to both under **Clients > (client) > Client scopes >
Add client scope**, as **Default**.

#### 2.4 Create a user

- In the new realm, create a user and assign relevant roles.
  (Usually you will want at least "user_app" and/or "admin_app" role to be able to load the basic app config.  
  If the roles are not visible in "Assign roles" dialog, you may need to change the "Filter by realm roles".)
- Note that the imported realm enforces a password policy, so the `docker` password used
  elsewhere in this guide is rejected here — the password needs at least one upper-case
  character.

### Step 3: Set Up CouchDB (todo: improve this by automatic script)

The `app`, `app-attachments`, `aam-backend-state`, `report-calculation` and `notification-webhook`
databases are created automatically by `aam-backend-service` the first time it starts successfully — you do
not create them by hand. If CouchDB is still empty here, `aam-backend-service` did not come up;
check `docker compose logs aam-backend-service` before continuing.

> Because of that ordering, `replication-backend` may have started while `app` did not yet
> exist. It gives up permanently after a few attempts and logs
> `SUSTAINED OUTAGE: Changes feed request failed` with `Database does not exist`.
> Restart it once the databases are there:
>
> ```shell
> docker compose restart replication-backend
> ```

- Access CouchDB
  at [https://aam.localhost/db/couchdb/_utils/#database/app/_all_docs](https://aam.localhost/db/couchdb/_utils/#database/app/_all_docs).
    - username: `admin`
    - password: `docker`
- Add a document of type **Config:CONFIG_ENTITY** to the `app` database
    - e.g.,
      from [dev.aam-digital.net CouchDB instance](https://dev.aam-digital.net/db/couchdb/_utils/#database/app/Config%3ACONFIG_ENTITY).
      **Note: If you get an error while adding a document (e.g. document update conflict warning) remove the "_rev": "
      value".**
    - or in a demo system with generated data, navigate to "Admin > Admin Overview" and click "Download
      configuration". (the downloaded json needs to be copied into a new CouchDb Document
      `{ "_id": "Config:CONFIG_ENTITY", "data": <downloaded config> }`)
- Add a document of type **Config:Permissions** to the `app` database:

```
{
  "_id": "Config:Permissions",
  "data": {
    "public": [
      {
        "subject": [
          "Config",
          "SiteSettings",
          "PublicFormConfig",
          "ConfigurableEnum"
        ],
        "action": "read"
      }
    ],
    "default": [
      {
        "subject": "all",
        "action": "read"
      }
    ],
    "admin_app": [
      {
        "subject": "all",
        "action": "manage"
      }
    ]
  }
}
```

### Step 4: Configure the replication-backend

Retrieve the `public_key` for **dummy-realm**
from [https://keycloak.localhost/realms/dummy-realm](https://keycloak.localhost/realms/dummy-realm) (a single
value) and add it to the `.env` file as `REPLICATION_BACKEND_PUBLIC_KEY`. If you instead look under
Admin Console > Realm settings > Keys, you'll see several — use the **public key from the `RS256`
algorithm** entry, not `HS256`/`AES` or the others.

```
# from
REPLICATION_BACKEND_PUBLIC_KEY=<the-content-of-"public_key"-from-here-https://keycloak.localhost/realms/dummy-realm>

# to
REPLICATION_BACKEND_PUBLIC_KEY=MIIBI....
```

Restart the deployment to use the updated settings:

```shell
docker compose down && docker compose up -d
```

### Step 5: Start the Frontend

In your local repository of [ndb-core](https://github.com/Aam-Digital/ndb-core):

1. Create `src/assets/config.json` with the following settings, in order to run the app in "synced" mode
   using the backend services. That file overrides `environment.ts` and is git-ignored, so your
   local setup stays out of `git status`; editing the tracked `environment.ts` works too, but is
   easy to commit by accident:

```json
{
  "session_type": "synced",
  "demo_mode": false
}
```

2. Update `assets/keycloak.json` with the following settings (the values below are already the
   defaults committed in ndb-core, so usually there is nothing to change)

```
{
  "realm": "dummy-realm",
  "auth-server-url": "https://keycloak.localhost",
  "ssl-required": "external",
  "resource": "app",
  "public-client": true,
  "confidential-port": 0
}

```

3. Start the frontend:

```shell
# https://github.com/Aam-Digital/ndb-core
npm start
```

`npm start` already runs `ng serve --host 0.0.0.0`, which is what the reverse-proxy needs — no
change to `package.json` required.

**Attention**

Open the app at [https://aam.localhost/](https://aam.localhost/), not at `localhost:4200`.
Only the proxied hostname can reach the backend services and Keycloak.

### Further Steps (optional):

#### Configure modules

Refer to the Module READMEs at [docs/modules](/docs/modules) to set up specific modules like Notification:

Note that `FEATURES_NOTIFICATIONAPI_ENABLED=true` in `.env.example` only enables the module — push
notifications stay off until you supply real Firebase credentials for
`NOTIFICATIONFIREBASECONFIGURATION_CREDENTIALFILEBASE64` (which ships as a placeholder) **and** set
`FEATURES_NOTIFICATIONAPI_MODE=firebase` (commented out in `.env.example`). Set both together: without
the mode, devices still register but no push is sent and `POST /v1/notification/message/device-test`
returns 404; with the mode but the placeholder credential, the service fails to start. The
service reports on startup whether notification email is on and, if not, why (email needs an SMTP
host, a sender address and the Keycloak access, see [notification.md](/docs/modules/notification.md)):

```
Notification email is off: no SMTP host configured. To send notifications by email, set [spring.mail.host, notification.email.from, keycloak.server-url].
```

Similarly, PDF reports (`FEATURES_EXPORTAPI_ENABLED`) need `aam-render-api-client-configuration`
set up — it ships with no defaults outside the `local-development` profile (which docker-compose
doesn't activate), so just flipping the feature flag crashes the service on startup. To enable it:

1. Create a confidential Keycloak client for Carbone auth in **dummy-realm** (client ID e.g.
   `aam-backend-pdf-client`, client authentication on, service account roles enabled, standard flow and
   direct access grants off — no realm-management roles needed here) and copy its secret from the
   **Credentials** tab. This stack has no oauth2-proxy in front of Carbone, so the client needs none of the
   audience mapper that [`carbone-render-client.json`](../../application/aam-backend-service/keycloak/carbone-render-client.json)
   defines for the hosted setup.
2. Add to your `.env`:
   ```env
   FEATURES_EXPORTAPI_ENABLED=true
   AAM_RENDER_API_CLIENT_CONFIGURATION_BASE_PATH=https://aam.localhost/carbone-io
   AAM_RENDER_API_CLIENT_CONFIGURATION_AUTH_CONFIG_CLIENT_ID=aam-backend-pdf-client
   AAM_RENDER_API_CLIENT_CONFIGURATION_AUTH_CONFIG_CLIENT_SECRET=<secret from step 1>
   AAM_RENDER_API_CLIENT_CONFIGURATION_AUTH_CONFIG_TOKEN_ENDPOINT=https://keycloak.localhost/realms/dummy-realm/protocol/openid-connect/token
   ```
   (the `local-development` profile's own default for this last one points at a realm called
   `aam-digital`, which doesn't exist in this local setup — use `dummy-realm` instead.)

You also need a reachable Carbone instance for this to actually render anything — `carbone-io` in
`docker-compose.yml` is `linux/amd64`-only; see
["arm64 hosts: Carbone PDF rendering workaround"](#arm64-hosts-carbone-pdf-rendering-workaround) in
Tips and tricks if you're not on `x86_64`.

-----

## Verify your setup

Once you have worked through the steps above:

```shell
# all containers up; aam-backend-service must NOT be restarting or exited
docker compose ps

# reverse-proxy answers
curl https://aam.localhost/hello

# the backend created its databases
curl -s -u admin:docker https://aam.localhost/db/couchdb/_all_dbs
# -> ["_users","aam-backend-state","app","app-attachments","notification-webhook","report-calculation"]
```

Then open [https://aam.localhost/](https://aam.localhost/) and log in with the user you created
in Step 2.4. You should reach the app's dashboard, not the demo setup wizard.

If `aam-backend-service` keeps exiting, its log names the reason on the last few lines —
unbound configuration properties, for example, show up there as startup failures.

-----

## Tips and tricks

### arm64 hosts: Carbone PDF rendering workaround

The `carbone/carbone-ee` image is published only for `linux/amd64`. On any `arm64` host — Apple Silicon Macs (M1 / M2 / M3 / M4), Windows on ARM (e.g. Surface Pro X, Snapdragon devices), Linux on arm64 — it runs through emulation, and the embedded Chromium process used to convert documents to PDF crashes during every render (qemu/GPU errors). The container starts and `/status` responds, but `POST /render/{templateId}` either hangs or returns an empty/failed result. The frontend's bulk-PDF action will show "Generated 0 of N files." in this state.

There is no fix on the local side. You need a Carbone container running on an `x86_64` Linux host and tunnel it back to your machine, then point the local backend at the tunnel.

- **External / open-source contributors:** you do **not** have access to the Aam-Digital dev server. Two options:
  - **Recommended:** open a discussion on the PR or issue asking the maintainers for help. We can confirm your feature works on our infrastructure during review.
  - **Self-hosted:** if you need to verify PDF rendering yourself, run an `x86_64` Linux VM (any cloud, e.g. a small Hetzner / AWS / DigitalOcean instance) and start the Carbone container there using the same steps below.

Once you have an `x86_64` host you can reach over SSH, follow the workaround:

> **Aam-Digital internal contributors:** rather than standing up a temp container, you can point
> your local backend straight at the existing dev-cluster Carbone instance
> (`https://pdf.dev-cluster.aam-digital.net`) and copy the render-api auth values from
> `config/aam-backend-service/application.env` on that server into your local `.env`. Simpler than
> the tunnel below, but only works if you have access to that server — external contributors
> should use the steps below instead.

Quick steps:

1. On an `x86_64` Linux host you have SSH access to, start a temp Carbone container:
   ```bash
   NAME=<test-container>-carbone
   WORKDIR=/tmp/$NAME
   mkdir -p "$WORKDIR/config" "$WORKDIR/template" "$WORKDIR/render"
   cat > "$WORKDIR/config/config.json" <<'EOF'
   {
     "port": 4000,
     "bind": "127.0.0.1",
     "factories": 1,
     "authentication": false,
     "jwtAudience": "carbone-ee",
     "templatePathRetention": 0,
     "maxDataSize": 62914560,
     "nbReportMaxPerBatch": 200
   }
   EOF
   docker run -d --name "$NAME" \
     -p 127.0.0.1:4001:4000 \
     -v "$WORKDIR/config":/app/config \
     -v "$WORKDIR/template":/app/template \
     -v "$WORKDIR/render":/app/render \
     --restart unless-stopped \
     carbone/carbone-ee
   ```

2. On your local machine, open the tunnel (keep this terminal open for the session). Works in macOS Terminal, Linux shells, Windows PowerShell, WSL, or Git Bash:
   ```bash
   ssh -N -L 0.0.0.0:4001:127.0.0.1:4001 <dev-server-host>
   ```
   The bind address must be `0.0.0.0` because the local backend container reaches the tunnel through `host.docker.internal`, not `localhost`.

3. In `docs/developer/.env`, set the render base path to the tunnel:
   ```env
   AAM_RENDER_API_CLIENT_CONFIGURATION_BASE_PATH=http://host.docker.internal:4001
   ```
   Keep the rest of your local dummy-Keycloak auth values; do not copy any dev/prod secrets.

4. Restart only the backend so it picks up the new base path:
   ```bash
   cd docs/developer
   docker compose up -d --force-recreate aam-backend-service
   ```

5. Re-upload your template through the running app's Admin → Export Templates view. Carbone stores template IDs inside the engine, and the temp container starts empty.

After this you can render single PDFs and bulk PDFs (ZIP or combined) from your local frontend the same way x86_64 developers can.

**Note on `nbReportMaxPerBatch`:** the config field above is also required on dev / staging / prod Carbone instances if you intend to use the bulk render endpoint (`POST /v1/export/render-batch/{templateId}`). Without it set to a positive number, Carbone returns: `Unable to generate the document. Batch processing deactivated. nbReportMaxPerBatch = 0`.

### Accessing the Local Environment

- ndb-core (frontend): [https://aam.localhost/](https://aam.localhost/)
- replication-backend: [https://aam.localhost/db](https://aam.localhost/db)
- aam-backend-service: [https://aam.localhost/api](https://aam.localhost/api)
- maildev (smtp-trap): [https://aam.localhost/maildev/](https://aam.localhost/maildev/)
- Keycloak: [https://keycloak.localhost](https://keycloak.localhost)
- CouchDB: [https://aam.localhost/db/couchdb](https://aam.localhost/db/couchdb)
- CouchDB Admin: [https://aam.localhost/db/couchdb/_utils/](https://aam.localhost/db/couchdb/_utils/) (the final "/" is
  important!)

### developer credentials

For easy start in local development, we create some default accounts.

Unless otherwise specified, the default credentials are:

- username: `admin`
- password: `docker`

### Reset http/https redirect cache in chrome

Sometimes, when you're playing around with `http(s)://` redirects in your browser,
Chrome will cache the redirect for some time. When you explicit want to open
the `http://` version of an url, but Chrome will not let you:

- go to `chrome://net-internals/#hsts`
- insert your domain in the `Delete domain security policies` section
- press `delete`

You can open the `http://` version directly again.

### Running services locally instead of docker images

This setup provides all services, including the aam-services backend in this repository, through their docker images.
To test backend code locally, you can adjust the reverse-proxy to point to a local version of a service
(e.g. to test a development version of accounts or replication-backend in this integrated environment).
For this, edit the [Caddyfile](Caddyfile) and replace the relevant line of the reverse-proxy
to use an address through `host.docker.internal` to point to your local machine
(see comments in Caddyfile).

Please note that the .env files here in this directory are not automatically used as environment variables
in a locally started service like this code base.

**`aam-backend-service` needs the Caddy certificate on its classpath.** The docker-compose setup
already bind-mounts this certificate into the container and points
`SPRING_SSL_BUNDLE_PEM_LOCAL_DEVELOPMENT_TRUSTSTORE_CERTIFICATE` at it, so this is only needed when
running `aam-backend-service` from source, outside Docker. To verify https connections, copy the
generated Caddy certificate into the service's resources directory:

```shell
# /aam-services
cp docs/developer/container-data/caddy-authorities/root.crt application/aam-backend-service/src/main/resources/reverse-proxy.crt
```