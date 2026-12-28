package se.kvrgic.matlistan

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.wear.phone.interactions.authentication.CodeChallenge
import androidx.wear.phone.interactions.authentication.CodeVerifier
import androidx.wear.phone.interactions.authentication.OAuthRequest
import androidx.wear.phone.interactions.authentication.OAuthResponse
import androidx.wear.phone.interactions.authentication.RemoteAuthClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val CLIENT_ID = "iHHna7sPmgFaDfs7BpzwLA"
private const val AUTH_HOST = "https://auth.alacart.io"

class SignedOutException : IOException("Signed out")

class Auth(private val context: Context, private val http: OkHttpClient) {
    private val prefs = context.getSharedPreferences("auth", Context.MODE_PRIVATE)
    private val refreshLock = Mutex()

    val isSignedIn: Boolean
        get() = prefs.contains("refresh_token")

    // MARK: Sign in

    suspend fun signIn() {
        val verifier = CodeVerifier()
        val state = UUID.randomUUID().toString()
        val authorizeUrl = Uri.parse("$AUTH_HOST/connect/authorize").buildUpon()
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", "read write")
            .appendQueryParameter("state", state)
            .build()
        val request = OAuthRequest.Builder(context)
            .setAuthProviderUrl(authorizeUrl)
            .setClientId(CLIENT_ID)
            .setCodeChallenge(CodeChallenge(verifier))
            .build()

        val response = authorize(request)
        if (response.getQueryParameter("state") != state) throw IOException("state mismatch")
        val code = response.getQueryParameter("code") ?: throw IOException("${response.getQueryParameter("error")}")

        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", request.requestUrl.getQueryParameter("redirect_uri")!!)
            .add("client_id", CLIENT_ID)
            .add("code_verifier", verifier.value)
            .build()
        requestTokens(form)
    }

    private suspend fun authorize(request: OAuthRequest): Uri = suspendCancellableCoroutine { continuation ->
        val client = RemoteAuthClient.create(context)
        val callback = object : RemoteAuthClient.Callback() {
            override fun onAuthorizationResponse(request: OAuthRequest, response: OAuthResponse) {
                client.close()
                val url = response.responseUrl
                if (url != null) continuation.resume(url) else continuation.resumeWithException(IOException("${response.errorCode}"))
            }

            override fun onAuthorizationError(request: OAuthRequest, errorCode: Int) {
                client.close()
                continuation.resumeWithException(IOException("$errorCode. Is the phone connected?"))
            }
        }
        client.sendAuthorizationRequest(request, context.mainExecutor, callback)
    }

    // MARK: Tokens

    suspend fun accessToken(rejected: String? = null): String = refreshLock.withLock {
        val current = prefs.getString("access_token", null)
        val expiresAt = prefs.getLong("expires_at", 0)
        if (current != null && current != rejected && System.currentTimeMillis() < expiresAt) return current

        val refreshToken = prefs.getString("refresh_token", null) ?: throw SignedOutException()
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .add("client_id", CLIENT_ID)
            .build()
        requestTokens(form)
        prefs.getString("access_token", null) ?: throw SignedOutException()
    }

    private suspend fun requestTokens(form: FormBody) = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("$AUTH_HOST/connect/token").post(form).build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (response.code == 400 && body.contains("invalid_grant")) {
                signOut()
                throw SignedOutException()
            }
            if (!response.isSuccessful) throw IOException("Token request failed: ${response.code}")

            val json = JSONObject(body)
            // Refresh tokens rotate, so the new one has to be on disk before anything else happens.
            prefs.edit()
                .putString("access_token", json.getString("access_token"))
                .putString("refresh_token", json.getString("refresh_token"))
                .putLong("expires_at", System.currentTimeMillis() + (json.optLong("expires_in", 3600) - 60) * 1000)
                .commit()
        }
    }

    /** Forgets the tokens on the watch. The next sign in starts over. */
    fun signOut() {
        prefs.edit().clear().apply()
    }

    /** Signs out and also tells the server, so that the refresh token stops working. */
    suspend fun revoke() = withContext(Dispatchers.IO) {
        val refreshToken = prefs.getString("refresh_token", null)
        signOut()
        if (refreshToken == null) return@withContext
        val form = FormBody.Builder().add("token", refreshToken).add("token_type_hint", "refresh_token").add("client_id", CLIENT_ID).build()
        try {
            http.newCall(Request.Builder().url("$AUTH_HOST/connect/revoke").post(form).build()).execute().close()
        } catch (e: IOException) {
            // The tokens are gone from the watch either way.
            Log.w("Matlistan", "Could not revoke the token", e)
        }
    }
}
