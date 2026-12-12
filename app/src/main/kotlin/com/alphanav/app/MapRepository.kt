package com.alphanav.app

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.alphanav.mapcore.OziMap
import com.alphanav.mapcore.OziMapParser
import java.nio.charset.Charset

/**
 * Загрузка карты из выбранной пользователем папки (SAF, ACTION_OPEN_DOCUMENT_TREE):
 * находим .map, читаем его, рядом ищем изображение карты по имени из .map.
 */
object MapRepository {

    data class Loaded(
        val map: OziMap,
        val imageUri: Uri,
        val mapName: String,
        val imageName: String
    )

    private val imageRegex = Regex(""".*\.(jpe?g|png|bmp|gif|tiff?)$""", RegexOption.IGNORE_CASE)

    fun load(context: Context, treeUri: Uri): Loaded {
        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: error("Папка недоступна: нет доступа к выбранному каталогу")

        val mapDoc = root.listFiles()
            .firstOrNull { it.isFile && it.name?.lowercase()?.endsWith(".map") == true }
            ?: error("В выбранной папке нет файла .map")

        val bytes = context.contentResolver.openInputStream(mapDoc.uri)?.use { it.readBytes() }
            ?: error("Не удалось прочитать ${mapDoc.name}")

        val info = OziMapParser.parse(decodeText(bytes))
        val map = OziMap(info)

        val desiredName = info.imageFileName
        var imageDoc = desiredName?.let { name -> root.findFile(name) }
        if (imageDoc == null) {
            imageDoc = root.listFiles().firstOrNull {
                it.isFile && it.name != null && imageRegex.matches(it.name!!)
            }
        }
        if (imageDoc == null) {
            error("Рядом с ${mapDoc.name} нет изображения карты (${desiredName ?: "имя не указано в .map"})")
        }

        return Loaded(
            map = map,
            imageUri = imageDoc.uri,
            mapName = mapDoc.name ?: "map",
            imageName = imageDoc.name ?: "image"
        )
    }

    /** .map бывает в windows-1251: пробуем UTF-8, при битых символах — cp1251. */
    private fun decodeText(bytes: ByteArray): String {
        val utf8 = String(bytes, Charsets.UTF_8)
        if (!utf8.contains('\uFFFD')) return utf8
        return runCatching { String(bytes, Charset.forName("windows-1251")) }.getOrDefault(utf8)
    }
}
