package com.aamdigital.aambackendservice.common.permission.core

import org.slf4j.LoggerFactory
import org.springframework.core.ParameterizedTypeReference
import org.springframework.http.MediaType
import org.springframework.web.client.RestClient

/**
 * Client for checking entity-level permissions via the replication-backend API.
 *
 * When no [RestClient] is provided (no replication-backend configured),
 * all permission checks permit by default (allow-all).
 * This is expected when the system runs without access control
 * (i.e. no Config:Permissions doc / all users have "manage all").
 */
class PermissionCheckClient(
    private val replicationBackendClient: RestClient? = null
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    /**
     * Like [checkPermissionsOrThrow], but answers "denied" for everyone if the check itself failed.
     * That is for callers that can safely do without, e.g. skip a notification.
     */
    fun checkPermissions(
        userIds: List<String>,
        entityId: String,
        action: String = "read"
    ): Map<String, Boolean> =
        try {
            checkPermissionsOrThrow(userIds, entityId, action)
        } catch (exception: PermissionCheckFailedException) {
            // ERROR, not WARN: denying means the notifications for this change are dropped, and WARN
            // sits below the Sentry minimum event level, so this would otherwise go unnoticed
            logger.error("Permission check request failed; denying by default", exception)
            emptyMap()
        }

    /**
     * @return for each user whether the action is permitted
     * @throws PermissionCheckFailedException if the replication-backend could not answer the check
     * (it is down, or rejected the request e.g. because the entity document does not exist),
     * which is different from a user being denied
     */
    fun checkPermissionsOrThrow(
        userIds: List<String>,
        entityId: String,
        action: String = "read"
    ): Map<String, Boolean> {
        if (userIds.isEmpty()) {
            return emptyMap()
        }

        if (replicationBackendClient == null) {
            logger.debug("PermissionCheckClient is not configured; allowing all permissions by default")
            return userIds.associateWith { true }
        }

        val request =
            PermissionCheckRequest(
                userIds = userIds,
                entityId = entityId,
                action = action
            )
        logger.debug(
            "Sending permission check: userIds={}, entityId={}, action={}",
            request.userIds,
            request.entityId,
            request.action
        )

        val responseBody =
            try {
                replicationBackendClient
                    .post()
                    .uri("/permissions/check")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(object : ParameterizedTypeReference<Map<String, PermissionCheckResult>>() {})
                    ?: emptyMap()
            } catch (exception: Exception) {
                throw PermissionCheckFailedException(entityId, exception)
            }

        return responseBody.entries
            .associate { entry ->
                val permissionValue = entry.value.permitted
                val errorCode = entry.value.error

                if (errorCode != null) {
                    logger.warn(
                        "Permission check for user {} returned error: {}",
                        entry.key,
                        errorCode
                    )
                } else if (permissionValue == null) {
                    logger.warn("Unexpected permission check response payload for user {}", entry.key)
                }

                entry.key to (permissionValue ?: false)
            }
    }
}

/** The permission check could not be answered, so it is unknown whether the user is permitted. */
class PermissionCheckFailedException(
    entityId: String,
    cause: Throwable
) : RuntimeException("Permission check for '$entityId' failed", cause)

/**
 * Request payload sent to the replication-backend `/permissions/check` endpoint.
 */
data class PermissionCheckRequest(
    val userIds: List<String>,
    val entityId: String,
    val action: String
)

data class PermissionCheckResult(
    val permitted: Boolean? = null,
    val error: String? = null
)
