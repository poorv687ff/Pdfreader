package com.example.data.cloud

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.util.Base64

private const val AUTH_TAG = "Auth"
private const val DEFAULT_WEB_CLIENT_ID_RES = "default_web_client_id"

fun Context?.findActivity(): Activity? {
    var current = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

private fun generateNonce(): String {
    val bytes = ByteArray(24)
    SecureRandom().nextBytes(bytes)
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}

private fun resolveWebClientId(context: Context): String? {
    return runCatching {
        val resId = context.resources.getIdentifier(
            DEFAULT_WEB_CLIENT_ID_RES,
            "string",
            context.packageName
        )
        if (resId == 0) null
        else context.getString(resId).trim().takeIf { it.isNotEmpty() }
    }.getOrNull()
}

/**
 * Silent background auto-sign-in attempt on app start using Credential Manager.
 * Returns null quietly when no authorized Google account is available or the user dismissed it.
 */
suspend fun attemptAutoSignIn(
    context: Context,
    auth: FirebaseAuth = FirebaseAuth.getInstance()
): FirebaseUser? {
    auth.currentUser?.let { return it }
    val activity = context.findActivity() ?: return null
    val serverClientId = resolveWebClientId(context) ?: return null

    return try {
        val credentialManager = CredentialManager.create(context)
        val googleIdOption = GetGoogleIdOption.Builder()
            .setServerClientId(serverClientId)
            .setFilterByAuthorizedAccounts(true)
            .setAutoSelectEnabled(true)
            .setNonce(generateNonce())
            .build()

        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build()

        val response = credentialManager.getCredential(
            request = request,
            context = activity
        )
        signInWithGoogleCredential(response.credential, auth)
    } catch (e: CancellationException) {
        throw e
    } catch (e: NoCredentialException) {
        Log.d(AUTH_TAG, "No authorized Google account for silent auto sign-in")
        null
    } catch (e: GetCredentialCancellationException) {
        Log.w(AUTH_TAG, "Auto sign-in cancelled by user", e)
        null
    } catch (e: Exception) {
        Log.w(AUTH_TAG, "Silent auto sign-in unavailable: ${e.message}")
        null
    }
}

/**
 * Interactive Google Sign-In flow launched from the visible "Sign in with Google" button.
 */
suspend fun onGoogleSignInClicked(
    context: Context,
    auth: FirebaseAuth = FirebaseAuth.getInstance()
): Result<FirebaseUser> {
    val activity = context.findActivity()
        ?: return Result.failure(IllegalStateException("Unable to find an active screen for Google Sign-In."))
    val serverClientId = resolveWebClientId(context)
        ?: return Result.failure(IllegalStateException("Google Sign-In configuration is missing."))

    return try {
        val credentialManager = CredentialManager.create(context)
        val signInOption = GetSignInWithGoogleOption.Builder(serverClientId)
            .setNonce(generateNonce())
            .build()

        val request = GetCredentialRequest.Builder()
            .addCredentialOption(signInOption)
            .build()

        val response = credentialManager.getCredential(
            request = request,
            context = activity
        )
        val user = signInWithGoogleCredential(response.credential, auth)
            ?: return Result.failure(IllegalStateException("Could not read Google account credentials."))
        Result.success(user)
    } catch (e: CancellationException) {
        throw e
    } catch (e: GetCredentialCancellationException) {
        Log.w(AUTH_TAG, "Google Sign-In cancelled by user", e)
        Result.failure(e)
    } catch (e: NoCredentialException) {
        Log.w(AUTH_TAG, "No Google account available on device", e)
        Result.failure(IllegalStateException("No Google account found on this device."))
    } catch (e: Exception) {
        Log.e(AUTH_TAG, "Google Sign-In failed", e)
        Result.failure(e)
    }
}

private suspend fun signInWithGoogleCredential(
    credential: androidx.credentials.Credential,
    auth: FirebaseAuth
): FirebaseUser? {
    if (credential is CustomCredential &&
        credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
    ) {
        return try {
            val googleIdTokenCredential = GoogleIdTokenCredential.createFrom(credential.data)
            val firebaseCredential = GoogleAuthProvider.getCredential(googleIdTokenCredential.idToken, null)
            auth.signInWithCredential(firebaseCredential).await().user
        } catch (e: GoogleIdTokenParsingException) {
            Log.e(AUTH_TAG, "Invalid Google ID token", e)
            null
        }
    }
    Log.w(AUTH_TAG, "Unexpected credential type: ${credential.type}")
    return null
}

/**
 * Signs out from Firebase Auth and clears Credential Manager state cleanly inside NonCancellable.
 */
suspend fun performGoogleSignOut(
    context: Context,
    auth: FirebaseAuth = FirebaseAuth.getInstance(),
    onClearLocalCloudState: suspend () -> Unit = {}
) {
    withContext(NonCancellable) {
        runCatching { onClearLocalCloudState() }
        runCatching { auth.signOut() }
        runCatching {
            CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
        }.onFailure { e ->
            Log.w(AUTH_TAG, "Failed to clear credential state", e)
        }
    }
}

@Composable
fun GoogleSignInButton(
    isLoading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onClick,
        enabled = !isLoading,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag("google_sign_in_button")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Signing in...",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.AccountCircle,
                    contentDescription = "Sign in with Google",
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Sign in with Google",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                )
            }
        }
    }
}
