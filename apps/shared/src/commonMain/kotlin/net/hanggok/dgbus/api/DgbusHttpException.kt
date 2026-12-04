package net.hanggok.dgbus.api

/**
 * A non-2xx answer from the server. [code] is the machine-readable `code` of the error body when
 * the server sends one (the v1 schema only guarantees `error`, which becomes [message]).
 * 426 / unsupported-version answers are plain instances of this class.
 *
 * [isAuthRejection] marks the answers of the access gateway for a missing or refused token
 * (401, 403 and the redirects to its login page, which the client does not follow).
 */
class DgbusHttpException(
    val status: Int,
    val code: String?,
    message: String,
) : Exception(message) {
    val isAuthRejection: Boolean get() = status in AUTH_REJECTED_STATUSES
}
