package app.pliko.core.net

import kotlinx.serialization.Serializable

@Serializable
enum class ServerType(val defaultPort: Int) {
    FTP(21), FTPS(21), SFTP(22), SMB(445), WEBDAV(80), WEBDAVS(443);
}

/** A saved network location. Passwords are encrypted by the app before they hit disk. */
@Serializable
data class ServerConfig(
    val id: String,
    val type: ServerType,
    val name: String,
    val host: String,
    val port: Int = type.defaultPort,
    val username: String = "",
    val password: String = "",
    /** Start folder on the server. For SMB the first segment is the share ("/share/dir"). */
    val path: String = "/",
    val anonymous: Boolean = false,
    /** FTP control encoding. */
    val encoding: String = "UTF-8",
    /** FTPS: implicit TLS (usually port 990) instead of explicit AUTH TLS. */
    val implicitTls: Boolean = false,
    /** FTP: use active mode instead of passive. */
    val activeMode: Boolean = false,
    /** SMB domain / workgroup. */
    val domain: String = "",
    /** SFTP: PEM private key used instead of / together with the password. */
    val privateKey: String = "",
) {
    val sourceId: String get() = "net:$id"

    /** Human readable address, e.g. "smb://192.168.1.10". */
    val address: String
        get() {
            val scheme = when (type) {
                ServerType.FTP -> "ftp"
                ServerType.FTPS -> "ftps"
                ServerType.SFTP -> "sftp"
                ServerType.SMB -> "smb"
                ServerType.WEBDAV -> "http"
                ServerType.WEBDAVS -> "https"
            }
            val portPart = if (port == type.defaultPort) "" else ":$port"
            return "$scheme://$host$portPart"
        }
}
