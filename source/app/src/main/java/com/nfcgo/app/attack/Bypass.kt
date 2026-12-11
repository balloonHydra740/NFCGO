package com.nfcgo.app.attack

import com.nfcgo.app.nfc.Crypto1
import com.nfcgo.app.nfc.hexToBytes
import com.nfcgo.app.nfc.toHex
import com.nfcgo.app.nfc.spacedHex

import com.nfcgo.app.data.NfcCard

/**
 * 终端放行策略：把“伪造卡”变成“能开门的卡”的分级方案。
 *
 * 现实里的门禁 / 梯控 / 停车场读卡器分四档，破解成本依次上升：
 *  1. 只读 UID（14443-3 层就放行）：任何 UID 可写卡都行；
 *  2. 读扇区数据但用固定默认密钥：整卡数据克隆即可；
 *  3. 读数据且认证密钥：需要连同尾块密钥一起克隆（或改造成同密钥）；
 *  4. 校验有效期 / 权限位 / 次数：需要伪造数据（[Forge]）。
 *
 * 本模块给出按成功率排序的步骤，每一步都能直接在“写入魔法卡”里执行。
 */
object Bypass {

    data class Step(
        val order: Int,
        val title: String,
        val detail: String,
        val mode: MagicCard.Mode,
        val copyTrailer: Boolean,
    )

    data class Plan(
        val profile: String,
        val steps: List<Step>,
        val notes: List<String>,
        val dataSectors: Int,
        val keyedSectors: Int,
    )

    fun plan(card: NfcCard): Plan {
        val dump = card.mifareClassic
        if (dump == null) {
            return Plan(
                profile = "非 M1 卡 / 无转储",
                steps = emptyList(),
                notes = listOf(
                    "当前卡片没有 MIFARE Classic 转储数据。",
                    "若是 CPU 卡（ISO-DEP），只能用 HCE 模拟；M1 门禁无法用手机 HCE 模拟" +
                        "（HCE 只到 14443-4，M1 在 14443-3 就被选中）。",
                ),
                dataSectors = 0,
                keyedSectors = 0,
            )
        }

        val dataSectors = dump.sectors.count { s ->
            s.blocks.dropLast(1).any { it.readable && it.hex.length == 32 && !isBlank(it.hex) }
        }
        val keyedSectors = dump.sectors.count { it.keyAHex != null || it.keyBHex != null }
        val readableSectors = dump.sectors.count { s -> s.blocks.any { it.readable } }
        val allBlank = dump.sectors.all { s ->
            s.blocks.dropLast(1).all { !it.readable || isBlank(it.hex) }
        }

        val profile = when {
            readableSectors == 0 -> "未取得任何扇区密钥"
            allBlank -> "UID-only 型（数据区空白或全 FF）"
            keyedSectors >= dump.sectorCount -> "全密钥可用型"
            else -> "部分密钥型（$readableSectors/${dump.sectorCount} 扇区）"
        }

        val steps = mutableListOf(
            Step(
                1,
                "极简克隆：只写 UID（BCC + SAK/ATQA 保持源卡）",
                "只覆盖块 0。对只校验 UID 的读卡器（门禁、道闸、部分梯控）立刻生效，" +
                    "写入量最小，失败也不破坏目标卡数据区。",
                MagicCard.Mode.UidOnly,
                copyTrailer = false,
            ),
            Step(
                2,
                "全镜像克隆：UID + 数据区（不写尾块）",
                "数据也要校验的读卡器（消费机、停车场、部分梯控）需要这一步。" +
                    "保留目标卡自己的密钥，避免把卡写死。",
                MagicCard.Mode.Full,
                copyTrailer = false,
            ),
            Step(
                3,
                "全镜像 + 尾块密钥",
                "读卡器要求与源卡相同的 KeyA/KeyB 才能读数据时必须复制尾块。" +
                    "注意：写完后目标卡密钥即被改写，回滚需要先有转储。",
                MagicCard.Mode.Full,
                copyTrailer = true,
            ),
        )

        val notes = mutableListOf<String>()
        notes += "先试第 1 步，刷卡不放行再升级到第 2、3 步；每次只改一步，便于定位读卡器校验点。"
        notes += "若读卡器能读卡但拒绝放行（红灯 / 蜂鸣），通常是有效期、权限位或次数被校验：" +
            "用「伪造数据」把有效期 +1 年或把权限字节置 FF 后再写。"
        if (keyedSectors < dump.sectorCount) {
            notes += "有 ${dump.sectorCount - keyedSectors} 个扇区密钥未取得，全镜像会跳过这些扇区；" +
                "建议先补齐密钥或改用仅 UID。"
        }
        if (dataSectors == 0 && readableSectors > 0) {
            notes += "数据区几乎没有有效内容：这类系统通常只认 UID，第 1 步成功率高。"
        }
        notes += "手机 HCE 无法模拟 M1：HCE 走 ISO-DEP（14443-4），M1 读卡器在 14443-3 就完成选择。" +
            "要“手机开门”只有两条路：UID 魔法卡贴手机壳，或终端本身是 CPU 卡（ISO-DEP）时用 HCE。"

        return Plan(profile, steps, notes, dataSectors, keyedSectors)
    }

    private fun isBlank(hex: String): Boolean {
        if (hex.isEmpty()) return true
        val bytes = runCatching { hex.hexToBytes() }.getOrNull() ?: return true
        return bytes.all { it == 0.toByte() } || bytes.all { it == 0xFF.toByte() }
    }

    /** 终端类型推断（给 UI 显示用）。 */
    fun terminalGuess(card: NfcCard): String {
        val dump = card.mifareClassic
        if (dump == null) {
            return if (card.techList.any { it.endsWith("IsoDep") }) "CPU 卡终端（ISO-DEP）" else "未知终端"
        }
        val allFf = dump.sectors.all { s ->
            s.blocks.dropLast(1).all { !it.readable || it.hex.all { c -> c == 'F' } }
        }
        return when {
            allFf -> "UID-only 读卡器（数据区全 F）"
            dump.sectors.any { it.accessBitsHex != null && it.accessBitsHex != "FF078069" } ->
                "数据校验型（访问位被定制）"
            else -> "数据校验型"
        }
    }
}
