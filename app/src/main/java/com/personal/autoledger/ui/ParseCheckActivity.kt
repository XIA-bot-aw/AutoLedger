package com.personal.autoledger.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import com.personal.autoledger.App
import com.personal.autoledger.R
import com.personal.autoledger.core.DateUtils
import com.personal.autoledger.core.IngestPreview
import com.personal.autoledger.parse.Money
import com.personal.autoledger.parse.ParseCheck
import com.personal.autoledger.parse.ParseTrace
import com.personal.autoledger.model.CategoryRule
import com.personal.autoledger.model.Observation

/**
 * 解析自检：把真实的通知 / 页面文本就地跑一遍解析规则。
 *
 * 这是没有真机时的排障入口，也是真机上「明明付了钱却没记账」时的第一现场：
 * 先看到「会不会入账、记成什么」，再看「卡在哪一步」，据此决定调常量还是调规则。
 * 全程只读文本与规则表，不写账目、不发通知、不改任何开关。
 */
class ParseCheckActivity : Activity() {

    private lateinit var app: App
    private var channel = ParseCheck.Channel.AUTO

    /** 最近一次自检的复制文本 */
    private var lastReport: String = ""

    private val chipIds: List<Pair<Int, ParseCheck.Channel>> by lazy {
        listOf(
            R.id.chip_auto to ParseCheck.Channel.AUTO,
            R.id.chip_notify_wechat to ParseCheck.Channel.NOTIFY_WECHAT,
            R.id.chip_notify_alipay to ParseCheck.Channel.NOTIFY_ALIPAY,
            R.id.chip_notify_bank to ParseCheck.Channel.NOTIFY_BANK,
            R.id.chip_page_wechat to ParseCheck.Channel.PAGE_WECHAT,
            R.id.chip_page_alipay to ParseCheck.Channel.PAGE_ALIPAY
        )
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(ThemeController.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeController.applyWindow(this)
        setContentView(R.layout.activity_parse_check)
        Ui.applyInsets(findViewById(R.id.parse_root))
        app = application as App

        findViewById<View>(R.id.parse_back).setOnClickListener { finish() }
        for ((id, ch) in chipIds) {
            findViewById<View>(id).setOnClickListener { selectChannel(ch) }
        }
        findViewById<View>(R.id.parse_run).setOnClickListener { runCheck() }
        findViewById<View>(R.id.parse_paste).setOnClickListener { pasteFromClipboard() }
        findViewById<View>(R.id.parse_clear).setOnClickListener { clearInput() }
        findViewById<View>(R.id.parse_copy).setOnClickListener { copyReport() }
        selectChannel(ParseCheck.Channel.AUTO)
    }

    // ------------------------------------------------------------------ 通道选择

    private fun selectChannel(target: ParseCheck.Channel) {
        channel = target
        for ((id, ch) in chipIds) {
            val view = findViewById<TextView>(id)
            val selected = ch == target
            view.setBackgroundResource(if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip)
            view.setTextColor(getColor(if (selected) R.color.on_primary else R.color.text_secondary))
        }
    }

    // ------------------------------------------------------------------ 输入

    private fun pasteFromClipboard() {
        val text = try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()
        } catch (t: Throwable) {
            null
        }
        if (text.isNullOrBlank()) {
            toast("剪贴板里没有可粘贴的文本")
            return
        }
        findViewById<EditText>(R.id.parse_input).setText(text)
        toast("已粘贴 ${text.length} 个字符")
    }

    private fun clearInput() {
        findViewById<EditText>(R.id.parse_input).setText("")
        lastReport = ""
        findViewById<TextView>(R.id.parse_result_title).text = "还没有自检结果"
        findViewById<TextView>(R.id.parse_result_subtitle).text = "选好来源、粘贴文本后点「开始自检」"
        findViewById<TextView>(R.id.parse_result_detail).apply {
            text = ""
            visibility = View.GONE
        }
        findViewById<TextView>(R.id.parse_result_steps).apply {
            text = ""
            visibility = View.GONE
        }
    }

    // ------------------------------------------------------------------ 自检

    private fun runCheck() {
        val text = findViewById<EditText>(R.id.parse_input).text.toString()
        if (text.isBlank()) {
            toast("请先粘贴通知或页面文本")
            return
        }
        // 解析本身是纯字符串运算，主线程直接跑；只有读分类规则需要走数据库队列
        val result = ParseCheck.run(channel, text)
        findViewById<TextView>(R.id.parse_result_title).text = "正在读取分类规则…"
        app.io.execute {
            val userRules = app.dao.getRules(CategoryRule.PRIORITY_USER)
            val builtinRules = app.dao.getRules(CategoryRule.PRIORITY_BUILTIN)
            app.main.post {
                if (isFinishing || isDestroyed) return@post
                render(result, userRules, builtinRules)
            }
        }
    }

    private fun render(
        result: ParseCheck.CheckResult,
        userRules: List<CategoryRule>,
        builtinRules: List<CategoryRule>
    ) {
        val predictions = HashMap<ParseCheck.Channel, IngestPreview.Prediction>()
        for (item in result.results) {
            val obs = item.observation ?: continue
            predictions[item.channel] = IngestPreview.predict(obs, userRules, builtinRules)
        }
        val primary = result.primary
        val extraHits = (result.hitCount - 1).coerceAtLeast(0)

        findViewById<TextView>(R.id.parse_result_title).text =
            if (result.hitCount == 0) "不会生成账目" else "可以生成账目"
        findViewById<TextView>(R.id.parse_result_subtitle).text = when {
            result.hitCount == 0 ->
                "所选通道按「宁可漏记、不可错记」的策略放弃了这段文本，下面写明卡在哪一步"
            primary == null -> "已解析出账目"
            else -> buildString {
                append(describeObservation(primary))
                predictions[primary.channel]?.let {
                    append("（").append(it.category).append(" · ").append(it.status.label).append("）")
                }
                if (extraHits > 0) {
                    append("；另有 ").append(extraHits).append(" 个通道也能解析，真实采集按 App 包名路由，以真机表现为准")
                }
            }
        }

        val detail = StringBuilder()
        for (item in result.results) {
            if (item.hit) {
                detail.append("✓ ").append(item.channel.label).append("：")
                    .append(describeObservation(item)).append('\n')
                predictions[item.channel]?.let { p ->
                    detail.append("     将记为 ").append(p.category).append(" · ").append(p.status.label)
                        .append("（").append(p.reason).append("）\n")
                }
            } else {
                detail.append("✗ ").append(item.channel.label).append("：")
                    .append(item.blockedReason.orEmpty()).append('\n')
            }
        }
        val detailView = findViewById<TextView>(R.id.parse_result_detail)
        detailView.text = detail.toString().trimEnd('\n')
        detailView.visibility = View.VISIBLE

        // 解析链路只展示一条：自动识别时取第一个命中的通道；指定通道时就是它自己
        val chain = if (result.channel == ParseCheck.Channel.AUTO) {
            result.results.firstOrNull { it.hit }
        } else {
            result.results.firstOrNull()
        }
        val stepsView = findViewById<TextView>(R.id.parse_result_steps)
        val steps = chain?.trace?.snapshot().orEmpty()
        if (steps.isEmpty()) {
            stepsView.visibility = View.GONE
        } else {
            stepsView.text = buildString {
                append("解析链路（").append(chain?.channel?.label.orEmpty()).append("）\n")
                for (step in steps) append(renderStep(step)).append('\n')
            }.trimEnd('\n')
            stepsView.visibility = View.VISIBLE
        }

        lastReport = buildString {
            append("【解析自检】来源：").append(result.channel.label).append('\n')
            append(detail.toString().trimEnd('\n')).append('\n')
            if (steps.isNotEmpty()) {
                append("解析链路（").append(chain?.channel?.label.orEmpty()).append("）\n")
                for (step in steps) append(renderStep(step)).append('\n')
            }
        }.trimEnd('\n')
    }

    private fun renderStep(step: ParseTrace.Step): String {
        val mark = if (step.passed) "✓" else "✗"
        return if (step.detail.isEmpty()) "$mark ${step.label}" else "$mark ${step.label} — ${step.detail}"
    }

    private fun describeObservation(item: ParseCheck.ChannelResult): String {
        val obs: Observation = item.observation ?: return "未生成账目"
        val merchant = obs.merchant.ifBlank { "商户未识别" }
        val method = obs.paymentMethod.ifBlank { "支付方式未知" }
        val time = DateUtils.formatShortDateTime(obs.txnTime) + if (obs.timeInferred) "（推断）" else ""
        return "${obs.type.label} ¥${Money.formatGrouped(obs.amountCents)} · $merchant · $method · $time"
    }

    // ------------------------------------------------------------------ 复制

    private fun copyReport() {
        if (lastReport.isEmpty()) {
            toast("还没有可复制的自检结果")
            return
        }
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("解析自检", lastReport))
            toast("已复制自检结果")
        } catch (t: Throwable) {
            toast("复制失败：系统剪贴板不可用")
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
