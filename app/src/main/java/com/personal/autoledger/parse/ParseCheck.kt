package com.personal.autoledger.parse

import com.personal.autoledger.model.Observation

/**
 * 解析自检（纯函数层，无 IO、无 Android 依赖）。
 *
 * 把一段真实的通知文本 / 页面文本按各采集通道原样跑一遍解析器，并且带上 [ParseTrace]，
 * 因此既能得到「会不会入账、会记成什么」，也能说清「卡在哪一步、为什么放弃」。
 * 自检只读不写：不产生账目、不改数据库、不发通知。
 */
object ParseCheck {

    /** 自检通道：前台页面的来源选择 */
    enum class Channel(val code: String, val label: String) {
        AUTO("AUTO", "自动识别"),
        NOTIFY_WECHAT("NOTIFY_WECHAT", "微信 · 通知"),
        NOTIFY_ALIPAY("NOTIFY_ALIPAY", "支付宝 · 通知"),
        NOTIFY_BANK("NOTIFY_BANK", "银行 · 通知"),
        PAGE_WECHAT("PAGE_WECHAT", "微信 · 页面"),
        PAGE_ALIPAY("PAGE_ALIPAY", "支付宝 · 页面");

        val isPage: Boolean get() = this == PAGE_WECHAT || this == PAGE_ALIPAY

        companion object {
            fun fromCode(code: String?): Channel = entries.firstOrNull { it.code == code } ?: AUTO
        }
    }

    /** 自动识别按此顺序尝试：通知优先（线上主要通道），页面在后 */
    val AUTO_ORDER: List<Channel> = listOf(
        Channel.NOTIFY_WECHAT, Channel.NOTIFY_ALIPAY, Channel.NOTIFY_BANK,
        Channel.PAGE_WECHAT, Channel.PAGE_ALIPAY
    )

    /** 单个通道的自检结果：observation 非空即「能入账」，trace 说明每一步的判定依据 */
    data class ChannelResult(val channel: Channel, val observation: Observation?, val trace: ParseTrace) {
        val hit: Boolean get() = observation != null
        val blockedReason: String? get() = trace.blockedStep?.let { "${it.label}：${it.detail}" }
    }

    /** 一次自检的完整结果；channel = AUTO 时 results 含全部通道，否则只含所选通道 */
    data class CheckResult(val channel: Channel, val text: String, val results: List<ChannelResult>) {
        val hitCount: Int get() = results.count { it.hit }

        /** 用于展示明细的通道：唯一命中时取命中通道，否则取所选 / 第一个通道 */
        val primary: ChannelResult? get() = results.firstOrNull { it.hit } ?: results.firstOrNull()
    }

    fun run(channel: Channel, text: String, capturedAt: Long = System.currentTimeMillis()): CheckResult =
        if (channel == Channel.AUTO) {
            CheckResult(channel, text, AUTO_ORDER.map { single(it, text, capturedAt) })
        } else {
            CheckResult(channel, text, listOf(single(channel, text, capturedAt)))
        }

    /** 跑单个通道；文本按「应用包名 + 整段文本」构造原始输入，不做任何字段猜测 */
    fun single(channel: Channel, text: String, capturedAt: Long = System.currentTimeMillis()): ChannelResult {
        val trace = ParseTrace()
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            trace.fail("文本非空", "请先粘贴通知或页面文本")
            return ChannelResult(channel, null, trace)
        }
        val observation = if (channel.isPage) {
            val pkg = if (channel == Channel.PAGE_WECHAT) PageParsers.PKG_WECHAT else PageParsers.PKG_ALIPAY
            PageParsers.parse(RawPage(pkg, splitLines(trimmed), capturedAt), trace)
        } else {
            val pkg = when (channel) {
                Channel.NOTIFY_WECHAT -> NotificationParsers.PKG_WECHAT
                Channel.NOTIFY_ALIPAY -> NotificationParsers.PKG_ALIPAY
                // 银行通道不预置包名：交给解析器按正文里的银行名称识别
                else -> ""
            }
            // 整段文本当作通知正文：标题留空，避免单行文本被当作标题后被正文过滤掉
            NotificationParsers.parse(RawNotification(pkg, "", trimmed, "", capturedAt), trace)
        }
        return ChannelResult(channel, observation, trace)
    }

    private fun splitLines(text: String): List<String> =
        text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
}
