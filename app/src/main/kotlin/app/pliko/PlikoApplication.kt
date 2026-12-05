package app.pliko

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import app.pliko.core.fs.FileOperations
import app.pliko.core.fs.LocalFileSource
import app.pliko.data.AppSettings
import app.pliko.data.MediaRepository
import app.pliko.data.StorageRepository
import app.pliko.data.TagsRepository
import app.pliko.data.UpdateChecker

class PlikoApplication : Application(), ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        app.pliko.util.Format.init(this)
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components { add(VideoFrameDecoder.Factory()) }
        .crossfade(true)
        .build()
}

/** Tiny manual DI container: one instance of each service for the whole app. */
class AppContainer(app: Application) {
    val settings = AppSettings(app)
    val localSource = LocalFileSource()
    val fileOperations = FileOperations()
    val storage = StorageRepository(app)
    val media = MediaRepository(app)
    val tags = TagsRepository(app)
    val updates = UpdateChecker(app)
}
