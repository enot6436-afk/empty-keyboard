package com.example.emptykeyboard

import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider

/**
 * FileProvider временных копий скриншотов.
 *
 * Отмечает момент, когда принимающее приложение действительно открыло файл.
 * По этой отметке видно, вставилась картинка или приложение только ответило
 * «принято» на `commitContent` и ничего не сделало: во втором случае
 * клавиатура пробует вставку из системного буфера.
 */
class ScreenshotProvider : FileProvider() {

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        RecentScreenshots.markShareRead()
        return super.openFile(uri, mode)
    }

    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? {
        RecentScreenshots.markShareRead()
        return super.openAssetFile(uri, mode)
    }
}
