# Power BI Module (implementation)
_for details about setup & usage of this module [see README in docs folder](../../../../../../../../docs/modules/powerbi.md)_

Only active with `FEATURES_POWERBIAPI_ENABLED=true` (`ConditionalOnPowerBiApiEnabled`, reported by `PowerBiFeatureInfoEndpoint`).

Users start and read refreshes of Power BI datasets ("dashboards") through `PowerBiController`;
administrators set up the service principal and the dashboards through `PowerBiAdminController`.

- `core/PowerBiRefreshService` is the flow: it checks the user's permission on the dashboard's `PowerBiRefresh:<key>`
  document (replication-backend, `PermissionCheckClient.checkPermissionsOrThrow`, so that a failed check is not a
  denial), refuses a start while a refresh runs, starts it, records it in the refresh log and waits a short time
  for the result (`PowerBiRefreshOptions`; the wait is counted on the clock, requests included).
- `client/PowerBiApiClient` is the only code that talks to Power BI and Microsoft's sign-in. It reuses a token for a few
  minutes. The history and refresh schedule are read-only and do not use up one of the daily refreshes.
  The time zone names of the schedule are Windows names: `core/WindowsTimeZones` maps them.
- `core/PowerBiSettingsService` validates and saves the settings. The client secret is encrypted
  (`CouchDbPowerBiSettingsRepository`); if it cannot be decrypted (the crypto secret changed), it counts as not set.
- `controller/PowerBiErrorResponses` maps `PowerBiError` to HTTP and logs the failures with their cause.

## Testing
The tests mock Power BI and Microsoft's sign-in with `MockWebServer`; there is no test against the real services.
