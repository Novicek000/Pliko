package app.pliko.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import app.pliko.data.Category

sealed interface Screen {
    data object Home : Screen
    data class Browser(val rootPath: String, val rootLabel: String, val startPath: String = rootPath, val startSearch: Boolean = false) : Screen
    data class CategoryList(val category: Category) : Screen
    data class TagFiles(val tagId: String) : Screen
    data object Settings : Screen
}

class Navigator {
    val stack = mutableStateListOf<Screen>(Screen.Home)
    /** Selected bottom tab on the home screen, kept while other screens are open. */
    var homeTab by mutableIntStateOf(0)
    val current: Screen get() = stack.last()
    fun push(screen: Screen) { stack.add(screen) }
    fun pop(): Boolean {
        if (stack.size <= 1) return false
        stack.removeAt(stack.lastIndex)
        return true
    }
}

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("No navigator") }
