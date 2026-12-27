package de.cekay.sonostvwidget.auth

import android.app.Activity
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.OAuthProvider
import de.cekay.sonostvwidget.BuildConfig
import de.cekay.sonostvwidget.logging.LogLevel
import de.cekay.sonostvwidget.logging.RemoteDebugLogger
import kotlinx.coroutines.tasks.await

object GoogleAuthHelper {

    suspend fun signInWithGoogle(activity: Activity): Result<FirebaseUser> {
        // 1. Primary path: Native 1-Tap Android Credential Manager bottom sheet
        try {
            val credentialManager = CredentialManager.create(activity)
            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(BuildConfig.WEB_CLIENT_ID)
                .setAutoSelectEnabled(false)
                .build()

            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()

            val result = credentialManager.getCredential(
                request = request,
                context = activity
            )

            val credential = result.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
                val firebaseCred = GoogleAuthProvider.getCredential(googleIdTokenCredential.idToken, null)
                val authResult = FirebaseAuth.getInstance().signInWithCredential(firebaseCred).await()
                val user = authResult.user
                    ?: return Result.failure(IllegalStateException("Firebase User war nach Login null."))
                RemoteDebugLogger.log(
                    LogLevel.INFO,
                    "Auth",
                    "Google Sign-In erfolgreich (Credential Manager): ${user.displayName ?: user.uid}"
                )
                return Result.success(user)
            }
        } catch (_: GetCredentialCancellationException) {
            return Result.failure(IllegalStateException("Google-Anmeldung abgebrochen."))
        } catch (credentialError: Throwable) {
            RemoteDebugLogger.log(
                LogLevel.WARN,
                "Auth",
                "Credential Manager nicht verfügbar (${credentialError.javaClass.simpleName}: ${credentialError.message}), nutze Web-OAuth-Fallback..."
            )
        }

        // 2. Resilient fallback: Chrome Custom Tab OAuth provider via FirebaseAuth
        return try {
            val provider = OAuthProvider.newBuilder("google.com").build()
            val pending = FirebaseAuth.getInstance().pendingAuthResult
            val authResult = if (pending != null) {
                pending.await()
            } else {
                FirebaseAuth.getInstance()
                    .startActivityForSignInWithProvider(activity, provider)
                    .await()
            }
            val user = authResult.user
                ?: return Result.failure(IllegalStateException("Kein Benutzer nach Web-OAuth zurückgegeben."))
            RemoteDebugLogger.log(
                LogLevel.INFO,
                "Auth",
                "Google Sign-In erfolgreich (Custom Tab OAuth): ${user.displayName ?: user.uid}"
            )
            Result.success(user)
        } catch (t: Throwable) {
            RemoteDebugLogger.log(
                LogLevel.ERROR,
                "Auth",
                "Google Sign-In fehlgeschlagen: ${t.message}"
            )
            Result.failure(t)
        }
    }

    fun signOut() {
        FirebaseAuth.getInstance().signOut()
        RemoteDebugLogger.log(LogLevel.INFO, "Auth", "Von Google Cloud-Sync abgemeldet.")
    }
}
