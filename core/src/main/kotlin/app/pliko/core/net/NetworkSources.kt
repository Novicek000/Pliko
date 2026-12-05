package app.pliko.core.net

import app.pliko.core.fs.FileSource
import java.io.File

object NetworkSources {
    fun create(config: ServerConfig, tempDir: File): FileSource = when (config.type) {
        ServerType.FTP, ServerType.FTPS -> FtpFileSource(config)
        ServerType.SFTP -> SftpFileSource(config)
        ServerType.SMB -> SmbFileSource(config)
        ServerType.WEBDAV, ServerType.WEBDAVS -> WebDavFileSource(config, tempDir)
    }

    /** Start path inside the source for a config (WebDAV puts its path into the base URL). */
    fun startPath(config: ServerConfig): String = when (config.type) {
        ServerType.WEBDAV, ServerType.WEBDAVS -> "/"
        else -> app.pliko.core.fs.PathUtils.normalize(config.path)
    }
}
