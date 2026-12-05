package app.pliko.core.cloud

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

@Serializable
enum class CloudProvider { DROPBOX, GOOGLE_DRIVE, ONEDRIVE, OWNCLOUD }

data class OAuthConfig(
    val authUrl: String,
    val tokenUrl: String,
    val clientId: String,
    val clientSecret: String? = null,
    val scopes: String,
    val extraAuthParams: Map<String, String> = emptyMap(),
)

@Serializable
data class OAuthTokens(val accessToken: String, val refreshToken: String?, val expiresAt: Long)

class AuthExpiredException(message: String) : IOException(message)

object OAuth {
    /** Loopback redirect served by Pliko's own local HTTP server. */
    const val REDIRECT_PORT = 53682
    const val REDIRECT_URI = "http://127.0.0.1:$REDIRECT_PORT/"

    private val random = SecureRandom()
    internal val json = Json { ignoreUnknownKeys = true }

    fun config(provider: CloudProvider, clientId: String, clientSecret: String?): OAuthConfig = when (provider) {
        CloudProvider.DROPBOX -> OAuthConfig(
            authUrl = "https://www.dropbox.com/oauth2/authorize",
            tokenUrl = "https://api.dropboxapi.com/oauth2/token",
            clientId = clientId,
            clientSecret = clientSecret?.takeIf { it.isNotBlank() },
            scopes = "account_info.read files.metadata.read files.metadata.write files.content.read files.content.write",
            extraAuthParams = mapOf("token_access_type" to "offline"),
        )
        CloudProvider.GOOGLE_DRIVE -> OAuthConfig(
            authUrl = "https://accounts.google.com/o/oauth2/v2/auth",
            tokenUrl = "https://oauth2.googleapis.com/token",
            clientId = clientId,
            clientSecret = clientSecret?.takeIf { it.isNotBlank() },
            scopes = "https://www.googleapis.com/auth/drive",
            extraAuthParams = mapOf("access_type" to "offline", "prompt" to "consent"),
        )
        CloudProvider.ONEDRIVE -> OAuthConfig(
            authUrl = "https://login.microsoftonline.com/common/oauth2/v2.0/authorize",
            tokenUrl = "https://login.microsoftonline.com/common/oauth2/v2.0/token",
            clientId = clientId,
            clientSecret = null,
            scopes = "Files.ReadWrite.All User.Read offline_access",
        )
        CloudProvider.OWNCLOUD -> error("ownCloud uses WebDAV with a password")
    }

    class Pkce(val verifier: String, val challenge: String, val state: String)

    fun pkce(): Pkce {
        val bytes = ByteArray(48).also { random.nextBytes(it) }
        val verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val challenge = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        val state = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(16).also { random.nextBytes(it) })
        return Pkce(verifier, challenge, state)
    }

    fun authorizationUrl(cfg: OAuthConfig, pkce: Pkce, redirectUri: String = REDIRECT_URI): String =
        cfg.authUrl.toHttpUrl().newBuilder()
            .addQueryParameter("response_type", "code")
            .addQueryParameter("client_id", cfg.clientId)
            .addQueryParameter("redirect_uri", redirectUri)
            .addQueryParameter("scope", cfg.scopes)
            .addQueryParameter("state", pkce.state)
            .addQueryParameter("code_challenge", pkce.challenge)
            .addQueryParameter("code_challenge_method", "S256")
            .apply { cfg.extraAuthParams.forEach { (k, v) -> addQueryParameter(k, v) } }
            .build().toString()

    fun exchangeCode(http: OkHttpClient, cfg: OAuthConfig, code: String, pkce: Pkce, redirectUri: String = REDIRECT_URI): OAuthTokens {
        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", redirectUri)
            .add("client_id", cfg.clientId)
            .add("code_verifier", pkce.verifier)
            .apply { cfg.clientSecret?.let { add("client_secret", it) } }
            .build()
        return tokenRequest(http, cfg, form, null)
    }

    fun refresh(http: OkHttpClient, cfg: OAuthConfig, refreshToken: String): OAuthTokens {
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .add("client_id", cfg.clientId)
            .apply { cfg.clientSecret?.let { add("client_secret", it) } }
            .build()
        return tokenRequest(http, cfg, form, refreshToken)
    }

    private fun tokenRequest(http: OkHttpClient, cfg: OAuthConfig, form: FormBody, oldRefresh: String?): OAuthTokens {
        http.newCall(Request.Builder().url(cfg.tokenUrl).post(form).build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                if (resp.code == 400 || resp.code == 401) throw AuthExpiredException("OAuth: $text")
                throw IOException("OAuth HTTP ${resp.code}: $text")
            }
            val obj: JsonObject = json.parseToJsonElement(text).jsonObject
            val access = obj["access_token"]?.jsonPrimitive?.content ?: throw IOException("OAuth: no access_token")
            val refresh = obj["refresh_token"]?.jsonPrimitive?.content ?: oldRefresh
            val expiresIn = obj["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L
            return OAuthTokens(access, refresh, System.currentTimeMillis() + expiresIn * 1000)
        }
    }
}

/** Hands out a valid access token, refreshing it shortly before it expires. */
class TokenProvider(
    private val http: OkHttpClient,
    private val cfg: OAuthConfig,
    @Volatile private var tokens: OAuthTokens,
    private val onRefreshed: (OAuthTokens) -> Unit,
) {
    @Synchronized
    fun token(forceRefresh: Boolean = false): String {
        val t = tokens
        if (!forceRefresh && t.expiresAt - 60_000 > System.currentTimeMillis()) return t.accessToken
        val refresh = t.refreshToken ?: throw AuthExpiredException("No refresh token")
        val fresh = OAuth.refresh(http, cfg, refresh)
        tokens = fresh
        onRefreshed(fresh)
        return fresh.accessToken
    }
}
