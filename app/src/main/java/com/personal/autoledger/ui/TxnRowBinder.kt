package com.personal.autoledger.ui

import android.content.res.ColorStateList
import android.view.View
import android.widget.TextView
import com.personal.autoledger.R
import com.personal.autoledger.model.Transaction
import com.personal.autoledger.model.TxStatus
import com.personal.autoledger.model.TxType
import com.personal.autoledger.parse.Money

/** 统一绑定账单行（分组账单列表与待确认列表共用同一套视觉） */
object TxnRowBinder {

    /**
     * @param timeText 行内展示的时间文本（分组账单只显示时刻，待确认列表显示完整月日时分）
     */
    fun bind(view: View, t: Transaction, timeText: String) {
        val ctx = view.context
        val categoryColor = CategoryStyle.color(ctx, t.category)

        val avatar = view.findViewById<TextView>(R.id.item_avatar)
        avatar.text = CategoryStyle.glyph(t.category)
        avatar.setTextColor(categoryColor)
        avatar.backgroundTintList = ColorStateList.valueOf(Ui.withAlpha(categoryColor, 0.16f))

        view.findViewById<TextView>(R.id.item_merchant).text = t.merchant.ifBlank { "未识别商户" }

        val parts = ArrayList<String>(3)
        parts.add(t.category)
        parts.add(timeText)
        if (t.paymentMethod.isNotBlank()) parts.add(t.paymentMethod)
        view.findViewById<TextView>(R.id.item_sub).text = parts.joinToString(" · ")

        val amount = view.findViewById<TextView>(R.id.item_amount)
        amount.text = Money.formatSignedGrouped(t.type, t.amountCents)
        amount.setTextColor(ctx.getColor(if (t.type == TxType.INCOME) R.color.income else R.color.expense))

        val status = view.findViewById<TextView>(R.id.item_status)
        status.visibility = if (t.status == TxStatus.PENDING) View.VISIBLE else View.GONE

        val source = view.findViewById<TextView>(R.id.item_source)
        source.text = CategoryStyle.sourceShort(t.source)
        source.setTextColor(ctx.getColor(CategoryStyle.sourceColorRes(t.source)))
        source.backgroundTintList = ColorStateList.valueOf(ctx.getColor(CategoryStyle.sourceSoftRes(t.source)))
    }
}
