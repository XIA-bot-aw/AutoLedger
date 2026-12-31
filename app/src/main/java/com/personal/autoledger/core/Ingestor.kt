package com.personal.autoledger.core

import android.util.Log
import com.personal.autoledger.App
import com.personal.autoledger.Prefs
import com.personal.autoledger.model.IngestResult
import com.personal.autoledger.model.Observation
import com.personal.autoledger.model.Origin
import com.personal.autoledger.model.TxStatus

/**
 * 采集入库统一入口：通知监听服务解析出的观察结果交给这里。
 * 在 App.io 单线程队列上串行执行数据库事务；任何异常只记录日志并回滚，不产生错误账目。
 */
object Ingestor {
    private const val TAG = "Ingestor"

    fun submit(obs: Observation) {
        // 用户在设置页暂停自动记账后，采集结果直接丢弃，不入库也不提示
        if (!Prefs.isCaptureEnabled()) {
            RunLog.info("入库", "自动记账已暂停，忽略 ${obs.source.label} 的采集结果")
            return
        }
        // 页面采集通道单独开关：关闭后无障碍页面结果直接丢弃
        if (obs.origin == Origin.PAGE && !Prefs.isPageCaptureEnabled()) {
            RunLog.info("入库", "页面采集已关闭，忽略 ${obs.source.label} 的页面采集结果")
            return
        }
        val app = App.instance
        app.io.execute {
            try {
                val result: IngestResult = app.dao.ingest(obs)
                Prefs.recordCapture(obs.source.code, obs.observedAt)
                val outcome = when {
                    result.inserted -> "新增记录 #${result.id}（${result.category}）"
                    result.statusChanged -> "更新记录 #${result.id}（${result.status.label}）"
                    else -> "与已有记录重复或已合并，未新增"
                }
                RunLog.info("入库", "${obs.source.label} ${obs.type.label} ¥${formatCents(obs.amountCents)}：$outcome")
                notifyIfNeeded(result, obs)
            } catch (t: Throwable) {
                RunLog.error("入库", "写入失败，已回滚：" + (t.message ?: t.javaClass.simpleName))
                Log.w(TAG, "采集入库失败，已回滚，不影响现有账目", t)
            }
        }
    }

    private fun formatCents(cents: Long): String {
        val yuan = cents / 100
        val fen = cents % 100
        return if (fen == 0L) yuan.toString() else yuan.toString() + "." + fen.toString().padStart(2, '0')
    }

    private fun notifyIfNeeded(result: IngestResult, obs: Observation) {
        // 仅在新记录产生、或待确认记录被补充确认时提示；重复页面事件合并时不重复提示
        if (result.inserted) {
            Notifier.notifyRecord(obs.source.label, result, obs)
        } else if (result.statusChanged && result.status == TxStatus.CONFIRMED) {
            Notifier.notifyRecord(obs.source.label, result, obs)
        }
    }
}
