/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.companion

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.utils.FileNames
import org.fcitx.fcitx5.android.utils.appContext
import timber.log.Timber
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipInputStream

/**
 * 伙伴主题仓库：磁盘布局、导入、素材解码。
 *
 * 磁盘布局与图标主题同构，一个主题一个目录：
 * ```
 * <externalFilesDir>/companion_themes/<主题名>/
 *   theme.json
 *   assets/idle_0.webp
 *   assets/typing_0.webp
 * ```
 * 目录名即主题 id（同时用于偏好持久化），`theme.json` 里的 `name` 只作显示名。
 */
object CompanionThemeManager {

    private const val ROOT_DIR_NAME = "companion_themes"
    private const val THEME_FILE_NAME = "theme.json"

    /** 主题 JSON 的大小上限：再大就不可能是一份主题声明。 */
    private const val MAX_JSON_BYTES = 512 * 1024

    /** ZIP 解压后的总大小上限，防止一个压缩炸弹把存储写满。 */
    private const val MAX_ZIP_TOTAL_BYTES = 32L * 1024 * 1024
    private const val MAX_ZIP_ENTRIES = 512

    /** 素材图片解码头寸上限，避免超大图直接吃掉内存。 */
    private const val MAX_SPRITE_SOURCE_PX = 768

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val rootDir: File? by lazy {
        val base = appContext.getExternalFilesDir(null) ?: appContext.filesDir
        File(base, ROOT_DIR_NAME).also { it.mkdirs() }
    }

    /** 已解码素材缓存：伙伴栏每帧都要取图，不能每帧读盘。 */
    private val bitmapCache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    // ---------------------------------------------------------------- 读取

    fun themeDirs(): List<File> =
        rootDir?.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }?.toList().orEmpty()

    fun listThemes(): List<CompanionTheme> = themeDirs().mapNotNull { dir ->
        runCatching { readThemeJson(File(dir, THEME_FILE_NAME)) }
            .onFailure { Timber.w(it, "无法读取伙伴主题 ${dir.name}") }
            .getOrNull()
    }.sortedBy { it.name }

    fun findTheme(id: String): CompanionTheme? {
        val dir = themeDirs().firstOrNull { it.name == id } ?: return null
        return runCatching { readThemeJson(File(dir, THEME_FILE_NAME)) }.getOrNull()
    }

    /** 当前启用主题的 id；空串表示还没有导入过主题。 */
    fun activeThemeId(): String = AppPrefs.getInstance().keyboard.companionThemeName.getValue()

    fun setActiveThemeId(id: String) {
        AppPrefs.getInstance().keyboard.companionThemeName.setValue(id)
    }

    /** 当前生效的主题；没有选中或选中项已被删除时回落到内置波浪。 */
    fun activeTheme(): CompanionTheme {
        val id = activeThemeId()
        if (id.isNotBlank()) {
            findTheme(id)?.let { return it }
        }
        return CompanionTheme.builtinWave()
    }

    /** 当前生效主题的 id（内置主题返回空串）。 */
    fun activeThemeResolvedId(): String =
        activeThemeId().takeIf { findTheme(it) != null }.orEmpty()

    // ---------------------------------------------------------------- 导入

    /**
     * 导入纯 JSON 主题：只允许「不带素材」的声明（波浪 / 参数）。
     *
     * 带帧图素材的主题必须走 ZIP，否则图片无处安放，导入后只会得到一堆空帧。
     */
    fun importFromJson(bytes: ByteArray): CompanionTheme {
        val theme = parseTheme(decodeThemeText(bytes))
        require(theme.allSpritePaths.isEmpty()) {
            "该主题声明了图片素材，请把 theme.json 和图片一起打包成 ZIP 再导入"
        }
        writeThemeDir(theme, sourceDir = null)
        return theme
    }

    /**
     * 导入 ZIP 主题：压缩包根目录放 `theme.json`，同目录（或子目录）放图片素材，
     * 素材路径按 theme.json 里的相对路径解析。
     */
    fun importFromZip(input: InputStream): CompanionTheme {
        val root = rootDir ?: error("存储不可用")
        val temp = File(root, ".import-${System.currentTimeMillis()}")
        try {
            extractZip(input, temp)
            val jsonFile = File(temp, THEME_FILE_NAME).takeIf { it.isFile }
                ?: temp.listFiles { f -> f.isFile && f.name.endsWith(".json", true) }
                    ?.firstOrNull()
                ?: error("压缩包里没有 theme.json")
            val theme = parseTheme(decodeThemeText(jsonFile.readBytes()))
            val missing = theme.allSpritePaths.filterNot { relative ->
                val file = File(temp, relative)
                file.isFile
            }
            require(missing.isEmpty()) {
                "素材缺失：" + missing.take(3).joinToString("、")
            }
            writeThemeDir(theme, sourceDir = temp)
            return theme
        } finally {
            runCatching { temp.deleteRecursively() }
        }
    }

    fun deleteTheme(id: String): Boolean {
        val dir = themeDirs().firstOrNull { it.name == id } ?: return false
        val ok = dir.deleteRecursively()
        if (ok) {
            AppPrefs.getInstance().keyboard.companionThemeName.getValue()
                .takeIf { it == id }?.let { setActiveThemeId("") }
            bitmapCache.evictAll()
        }
        return ok
    }

    // ---------------------------------------------------------------- 素材

    /** 把主题里的相对路径解析成磁盘文件；越界或不存在都返回 null。 */
    fun spriteFile(themeId: String, relativePath: String): File? {
        val dir = themeDirs().firstOrNull { it.name == themeId } ?: return null
        val file = File(dir, relativePath)
        return runCatching {
            val base = dir.canonicalFile
            val target = file.canonicalFile
            require(target.path.startsWith(base.path + File.separator))
            target.takeIf { it.isFile }
        }.getOrNull()
    }

    fun spriteBitmap(themeId: String, relativePath: String): Bitmap? {
        val file = spriteFile(themeId, relativePath) ?: return null
        val key = file.absolutePath + "@" + file.lastModified()
        bitmapCache.get(key)?.let { return it }
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / sample > MAX_SPRITE_SOURCE_PX ||
                bounds.outHeight / sample > MAX_SPRITE_SOURCE_PX
            ) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeFile(file.absolutePath, options)?.also { bitmapCache.put(key, it) }
        }.onFailure { Timber.w(it, "无法解码伙伴素材 $relativePath") }.getOrNull()
    }

    // ---------------------------------------------------------------- 内部

    private fun parseTheme(text: String): CompanionTheme {
        val theme = try {
            json.decodeFromString<CompanionTheme>(text)
        } catch (e: SerializationException) {
            // 原始报错只有 offset，用户看不懂；这里直接点明最常见的两个原因。
            throw IllegalArgumentException(
                "主题 JSON 解析失败（${e.message}）。请确认文件以 UTF-8 保存、内容为合法 JSON",
                e
            )
        }
        require(theme.name.isNotBlank()) { "主题缺少 name 字段" }
        require(theme.allSpritePaths.none { it.isBlank() }) { "sprites 里存在空路径" }
        require(theme.allSpritePaths.all { isSafeRelativePath(it) }) { "sprites 路径不合法" }
        // 参数统一收进安全范围：导入一份极值主题不应该把键盘高度撑坏。
        return theme.copy(overlay = theme.overlay.copy(params = theme.overlay.params.sanitized()))
    }

    private fun isSafeRelativePath(path: String, allowJson: Boolean = false): Boolean {
        val normalized = path.replace('\\', '/')
        if (normalized.startsWith("/") || normalized.contains(":")) return false
        if (normalized.split('/').any { it == ".." || it.isBlank() }) return false
        val ext = normalized.substringAfterLast('.', "").lowercase()
        return ext in SPRITE_EXTENSIONS || (allowJson && ext == "json")
    }

    private fun readThemeJson(file: File): CompanionTheme {
        require(file.isFile) { "缺少 $THEME_FILE_NAME" }
        require(file.length() <= MAX_JSON_BYTES) { "主题文件过大" }
        return parseTheme(decodeThemeText(file.readBytes()))
    }

    /**
     * 把主题文件解码成字符串。
     *
     * 用户常用记事本编辑主题文件：新版记事本默认存 UTF-8，旧版可能是 GBK，
     * 「另存为 Unicode」还会带 BOM。这里按 BOM → 严格 UTF-8 → GBK 的顺序尝试，
     * 都不行才报错，避免一份内容完全正确的文件因为编码被拒之门外。
     */
    private fun decodeThemeText(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) {
            return decodeStrict(bytes.copyOfRange(3, bytes.size), Charsets.UTF_8)
                ?: throw IllegalArgumentException("主题文件不是合法的 UTF-8（BOM 后内容无法解码）")
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        decodeStrict(bytes, Charsets.UTF_8)?.let { return it }
        // 回退：Windows 记事本旧版默认用系统 ANSI（中文即 GBK）。
        decodeStrict(bytes, Charset.forName("GBK"))?.let { return it }
        throw IllegalArgumentException("主题文件编码无法识别，请用 UTF-8 保存后重试")
    }

    /** 严格解码：遇到非法字节返回 null，而不是悄悄替换成问号。 */
    private fun decodeStrict(bytes: ByteArray, charset: Charset): String? = runCatching {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    }.getOrNull()

    /**
     * 把主题落到 `<root>/<id>/`：
     * - [sourceDir] 为 null（纯 JSON 导入）时只写 theme.json；
     * - ZIP 导入时把临时目录整体搬过去，替换旧版本。
     */
    private fun writeThemeDir(theme: CompanionTheme, sourceDir: File?) {
        val root = rootDir ?: error("存储不可用")
        val id = FileNames.sanitize(theme.name)
        require(id.isNotBlank()) { "主题名不合法" }
        val target = File(root, id)
        if (sourceDir == null) {
            target.mkdirs()
            // 纯 JSON 主题不允许带素材，写入前先清掉旧版遗留的素材，避免新旧混用。
            target.listFiles { f -> f.name != THEME_FILE_NAME }?.forEach { it.deleteRecursively() }
            File(target, THEME_FILE_NAME).writeText(json.encodeToString(theme))
        } else {
            if (target.exists()) target.deleteRecursively()
            if (!sourceDir.renameTo(target)) {
                sourceDir.copyRecursively(target, overwrite = true)
            }
            // 目录名才是 id：把 JSON 里的 name 统一成目录名之外的显示名即可，这里不改写。
        }
        bitmapCache.evictAll()
    }

    private fun extractZip(input: InputStream, target: File) {
        target.mkdirs()
        var total = 0L
        var entries = 0
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries++
                require(entries <= MAX_ZIP_ENTRIES) { "压缩包条目过多" }
                val name = entry.name.replace('\\', '/')
                if (entry.isDirectory) {
                    zip.closeEntry()
                    continue
                }
                require(isSafeRelativePath(name, allowJson = true)) { "压缩包内路径不合法：$name" }
                val out = File(target, name)
                // 双保险：即使名字通过了字符串校验，落盘前再确认没有跳出目标目录。
                require(
                    out.canonicalFile.path.startsWith(target.canonicalFile.path + File.separator)
                ) { "压缩包内路径越界：$name" }
                out.parentFile?.mkdirs()
                out.outputStream().use { os ->
                    val buffer = ByteArray(8 * 1024)
                    while (true) {
                        val read = zip.read(buffer)
                        if (read <= 0) break
                        total += read
                        require(total <= MAX_ZIP_TOTAL_BYTES) { "压缩包解压后过大" }
                        os.write(buffer, 0, read)
                    }
                }
                zip.closeEntry()
            }
        }
    }

    private val SPRITE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp")
}
