package com.nfcgo.app.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 卡包仓库：以 JSON 文件形式存储在应用私有目录 files/cards/ 下。 */
object CardRepository {

    var cards by mutableStateOf<List<NfcCard>>(emptyList())
        private set

    private lateinit var dir: File

    fun init(context: Context) {
        if (::dir.isInitialized) return
        dir = File(context.filesDir, "cards").apply { mkdirs() }
        reload()
    }

    fun reload() {
        if (!::dir.isInitialized) return
        cards = dir.listFiles { f -> f.isFile && f.extension == "json" }
            ?.mapNotNull { f -> runCatching { cardFromJson(JSONObject(f.readText())) }.getOrNull() }
            ?.sortedByDescending { it.createdAt }
            ?: emptyList()
    }

    fun get(id: String): NfcCard? = cards.firstOrNull { it.id == id }

    fun save(card: NfcCard) {
        if (!::dir.isInitialized) return
        val target = File(dir, "${card.id}.json")
        // 先写临时文件再原子替换，避免写到一半失败留下半个 JSON，
        // 下次 reload 时这张卡就永久丢失了。
        // 注意：不能「先 delete 再 renameTo」——delete 成功后 rename 若失败（卡顿 /
        // 权限 / 文件被占用），旧卡就没了。用 Files.move 的 ATOMIC_MOVE 一次性替换，
        // 要么整份换掉要么原文件完好；不支持原子移动时退回 REPLACE_EXISTING。
        val tmp = File(dir, "${card.id}.json.tmp")
        val ok = runCatching {
            tmp.writeText(card.toJson().toString())
            try {
                java.nio.file.Files.move(
                    tmp.toPath(), target.toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
                java.nio.file.Files.move(
                    tmp.toPath(), target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
            }
            true
        }.getOrDefault(false)
        if (!ok) {
            runCatching { tmp.delete() }
            return
        }
        cards = listOf(card) + cards.filterNot { it.id == card.id }
    }

    fun rename(id: String, name: String) {
        val card = get(id) ?: return
        val trimmed = name.trim()
        if (trimmed.isNotEmpty()) save(card.copy(name = trimmed))
    }

    fun delete(id: String) {
        if (!::dir.isInitialized) return
        File(dir, "$id.json").delete()
        cards = cards.filterNot { it.id == id }
    }

    fun exportJson(card: NfcCard): String = card.toJson().toString(2)

    fun newId(): String {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        return "card_${ts}_${(1000..9999).random()}"
    }
}
