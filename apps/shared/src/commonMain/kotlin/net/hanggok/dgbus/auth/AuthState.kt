package net.hanggok.dgbus.auth

sealed interface AuthState {
    /** The configured host needs no login (the open test host). */
    data object NotRequired : AuthState

    data object NeedsLogin : AuthState

    /** [expiresAt] is epoch milliseconds, null when the token carries no expiry. */
    data class Authenticated(val expiresAt: Long?) : AuthState

    data object Expired : AuthState
}
