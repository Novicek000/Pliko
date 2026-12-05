package app.pliko.core.cloud

import app.pliko.core.fs.FileSource
import app.pliko.core.net.WebDavFileSource
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import java.io.File

/** A connected cloud account. Tokens / passwords are encrypted by the app before saving. */
@Serializable
data class CloudAccount(
    val id: String,
    val provider: CloudProvider,
    val name: String,
    val email: String = "",
    val tokens: OAuthTokens? = null,
    /** ownCloud / Nextcloud */
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
) {
    val sourceId: String get() = "cloud:$id"
}

object CloudSources {
    fun create(
        account: CloudAccount,
        oauth: OAuthConfig?,
        http: OkHttpClient,
        tempDir: File,
        onTokens: (OAuthTokens) -> Unit,
    ): FileSource {
        if (account.provider == CloudProvider.OWNCLOUD) {
            return WebDavFileSource(account.sourceId, ownCloudDavUrl(account.serverUrl, account.username), account.username, account.password, tempDir, http)
        }
        val tokens = TokenProvider(http, oauth ?: error("Missing OAuth config"), account.tokens ?: error("Not signed in"), onTokens)
        return when (account.provider) {
            CloudProvider.DROPBOX -> DropboxFileSource(account.sourceId, tokens, http, tempDir)
            CloudProvider.GOOGLE_DRIVE -> GoogleDriveFileSource(account.sourceId, tokens, http, tempDir)
            CloudProvider.ONEDRIVE -> OneDriveFileSource(account.sourceId, tokens, http, tempDir)
            CloudProvider.OWNCLOUD -> error("unreachable")
        }
    }

    /** "https://cloud.example.com" + user -> WebDAV root of the user's files (ownCloud and Nextcloud). */
    fun ownCloudDavUrl(server: String, user: String): String {
        var s = server.trim().trimEnd('/')
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://$s"
        if (s.contains("/remote.php/")) return s
        return "$s/remote.php/dav/files/" + java.net.URLEncoder.encode(user, "UTF-8").replace("+", "%20")
    }
}
