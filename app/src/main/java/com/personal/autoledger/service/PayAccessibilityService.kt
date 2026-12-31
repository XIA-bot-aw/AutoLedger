package com.personal.autoledger.service

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.personal.autoledger.Prefs
import com.personal.autoledger.core.AccessibilityGuard
import com.personal.autoledger.core.Ingestor
import com.personal.autoledger.core.RunLog
import com.personal.autoledger.parse.PageParsers
import com.personal.autoledger.parse.PageThrottle
import com.personal.autoledger.parse.RawPage

/**
 * 无障碍服务：仅在微信、支付宝界面发生窗口变化时读取当前页面文本，解析支付成功页 / 账单详情页，
 * 补充商户名、支付方式与交易时间（通知本身不提供这些字段）。
 * 限制：仅处理配置中声明的两个包名；事件 500ms 节流；节点树遍历最多 300 个节点、深度 30；
 * 页面内容签名 10 秒内不重复解析；解析不通过或字段有歧义时直接放弃，不生成错误账目。
 */
class PayAccessibilityService : AccessibilityService() {

    private var lastSignature = ""
    private var lastAt = 0L
    private var lastEventAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        Prefs.setAccessibilityConnected(true)
        RunLog.info("无障碍", "无障碍服务已连接，可读取微信 / 支付宝支付页面")
        try {
            KeepAliveService.tryStart(this)
        } catch (t: Throwable) {
            Log.w(TAG, "尝试启动前台保活服务失败，已忽略", t)
        }
    }

    override fun onInterrupt() {
        RunLog.warn("无障碍", "无障碍服务被系统中断")
    }

    /**
     * 系统解绑（国产 ROM 省电回收、应用更新、权限被收回时都会发生）。
     * 统一交给 [AccessibilityGuard] 处理：记录断开时间、写日志、推一条可点击的提醒，
     * 并返回 true 让系统在可能时优先重新绑定本服务。
     */
    override fun onUnbind(intent: android.content.Intent?): Boolean = AccessibilityGuard.onUnbound(this)

    /** onUnbind 返回 true 后，系统重新绑定时会走这里（此时不保证已重新连接，仍以 onServiceConnected 为准） */
    override fun onRebind(intent: android.content.Intent?) {
        super.onRebind(intent)
        RunLog.info("无障碍", "系统重新绑定了无障碍服务")
    }

    override fun onDestroy() {
        Prefs.setAccessibilityConnected(false)
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        try {
            if (event == null) return
            val pkg = event.packageName?.toString() ?: return
            if (!PageParsers.isSupportedPackage(pkg)) return
            val type = event.eventType
            if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            ) return
            if (!Prefs.isCaptureEnabled() || !Prefs.isPageCaptureEnabled()) return

            val now = System.currentTimeMillis()
            if (now - lastEventAt < EVENT_THROTTLE_MS) return
            lastEventAt = now

            val root = rootInActiveWindow ?: return
            if (root.packageName?.toString() != pkg) return
            val lines = collectTexts(root)
            if (lines.isEmpty()) return

            val signature = pkg + "|" + lines.joinToString("\u0001").take(600)
            if (!PageThrottle.shouldProcess(signature, lastSignature, lastAt, now)) return
            lastSignature = signature
            lastAt = now

            val obs = PageParsers.parse(RawPage(pkg, lines, now)) ?: return
            RunLog.info(
                "页面",
                "识别到 ${obs.source.label} ${obs.type.label} ¥${formatCents(obs.amountCents)}" +
                    (if (obs.merchant.isNotBlank()) " 商户：${obs.merchant}" else "") +
                    (if (!obs.timeInferred) " 交易时间取自页面" else "")
            )
            Ingestor.submit(obs)
        } catch (t: Throwable) {
            RunLog.warn("页面", "页面解析异常：" + (t.message ?: t.javaClass.simpleName))
            Log.w(TAG, "页面解析异常，已忽略", t)
        }
    }

    /** 广度优先遍历当前窗口节点，收集可见文本（最多 MAX_NODES 个节点、深度 MAX_DEPTH） */
    private fun collectTexts(root: AccessibilityNodeInfo): List<String> {
        val out = ArrayList<String>()
        val queue = ArrayDeque<NodeDepth>()
        queue.add(NodeDepth(root, 0))
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val (node, depth) = queue.removeFirst()
            visited++
            node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
            node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() && !out.contains(it) }?.let { out.add(it) }
            if (depth >= MAX_DEPTH) continue
            val count = node.childCount
            for (i in 0 until count) {
                val child = node.getChild(i) ?: continue
                queue.add(NodeDepth(child, depth + 1))
            }
        }
        return out
    }

    private data class NodeDepth(val node: AccessibilityNodeInfo, val depth: Int)

    private fun formatCents(cents: Long): String {
        val yuan = cents / 100
        val fen = cents % 100
        return if (fen == 0L) yuan.toString() else yuan.toString() + "." + fen.toString().padStart(2, '0')
    }

    companion object {
        private const val TAG = "PayAccessibilityService"
        private const val EVENT_THROTTLE_MS = 500L
        private const val MAX_NODES = 300
        private const val MAX_DEPTH = 30
    }
}
