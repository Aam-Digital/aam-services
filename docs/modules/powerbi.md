# Aam Digital - Power BI API

## Overview

Lets users of the Aam Digital app update a Power BI dashboard on demand: the module starts a refresh of the
dashboard's Power BI dataset and reports its status. No data is sent to Power BI; the refresh makes Power BI
read its data sources again.

The backend calls the [Power BI REST API](https://learn.microsoft.com/en-us/rest/api/power-bi/datasets/refresh-dataset-in-group)
with a service principal (Microsoft Entra ID app registration, client credentials flow).
The credentials never reach the browser.

## Specification

[powerbi-api-v1.yaml](../api-specs/powerbi-api-v1.yaml) (the settings endpoint is part of the [admin API](../api-specs/admin-api-v1.yaml))

- `GET /v1/powerbi/dashboard`: the dashboards the user may see
- `POST /v1/powerbi/dashboard/{key}/refresh`: start a refresh, wait up to 30 seconds for it to finish
- `GET /v1/powerbi/dashboard/{key}/refresh`: the latest refresh, with how many refreshes started today and when the next day begins (read from Power BI's refresh history and refresh schedule, which do not use up a refresh)
- `GET|PUT /v1/admin/powerbi/settings`: service principal and up to 100 dashboards (admins only)

### Check if feature is enabled

```
> GET /actuator/features

// response:
{
  "powerbi": { "enabled": true }
}
```

## Setup

### 1. Power BI and Entra ID

1. Register an app in Microsoft Entra ID and create a client secret. Note the tenant id, client id and secret,
   and when the secret expires.
2. In the Power BI admin portal, allow service principals to use the Power BI APIs (tenant setting).
3. Add the app to the workspace of the dataset with at least the _Contributor_ role.
4. Note the workspace id and the dataset id (both in the dataset's URL in Power BI).

### 2. Enable the module

In the .env file: `FEATURES_POWERBIAPI_ENABLED=true`

Optional, with these defaults:

```yaml
powerbi-api-client-configuration:
  base-path: https://api.powerbi.com/v1.0/myorg
  response-timeout-in-seconds: 30
  # how long starting a refresh waits for it to finish before answering "RUNNING"
  refresh-wait-in-seconds: 30
  refresh-poll-interval-in-seconds: 2
  # where the app registration signs in (e.g. a mock server in tests)
  authority-base-path: https://login.microsoftonline.com
```

The client secret is stored encrypted with `crypto-configuration.secret`; changing that secret makes the stored
client secret unreadable, so it has to be entered again.

### 3. Configure the dashboards

An admin saves the service principal and the dashboards through `PUT /v1/admin/powerbi/settings`
(the admin UI of the app). The settings are stored in the `aam-backend-state` database, which is not
replicated to clients. The client secret is write-only: leave it out to keep the stored one.

Each dashboard gets a `key` (lower-case letters, digits and `-`) that is used in the API paths.

### 4. Permissions

Saving the settings writes one `PowerBiRefresh:<key>` document per dashboard into the `app` database.
replication-backend checks the user's permissions against this document:

| Action   | Allows                                  |
|----------|-----------------------------------------|
| `read`   | see the dashboard and its refresh status |
| `update` | start a refresh                         |

For example, a rule in `Config:Permissions` for users who may start a refresh:

```json
{ "subject": "PowerBiRefresh", "action": ["read", "update"] }
```

If the document is missing (e.g. it was deleted), every check is denied until an admin saves the settings again.
Without `aam-replication-backend-client-configuration.base-path`, all permission checks are allowed (as in the
notification module).

## Refresh limits

Power BI limits the refreshes of a dataset per day, depending on the license of the workspace (e.g. 8 for Pro,
48 for Premium Per User). Scheduled refreshes count towards the same limit.

- Starting a refresh first reads the latest one and answers `409` (`REFRESH_ALREADY_RUNNING`) without starting a
  second one, so a running refresh does not cost one of the daily refreshes.
- Power BI answers a start during a running refresh with HTTP 400 and the error code `RefreshInProgressException`;
  this is mapped to `409` as well, for two users pressing at the same time.
- Every other rejection (e.g. the daily limit) is answered with `422` (`REFRESH_REJECTED`) and Power BI's message.
  No access to the workspace (HTTP 401 or 403 from Power BI) is a problem of the setup and answered with `502`
  (`REQUEST_FAILED`). The refresh log keeps the HTTP status of a rejection next to its code.
- Power BI counts its day in the time zone of the dataset's refresh settings. The status therefore reports the
  refreshes that started since that day began (`refreshesToday`) and when the next day begins (`nextResetAt`). Power BI
  names the zone like Windows does; the names from the Americas to north and central Asia are mapped, and for any other
  name the two values are left out. The limit itself is not known to the API, so the number left is not reported.

## Refresh log

Each start is logged as a `PowerBiRefreshLog:<uuid>` document in the `aam-backend-state` database: dashboard key,
user, time, outcome (`STARTED` or the error code) and Power BI's request id. Power BI's own refresh history only
shows the service principal, not the user.
