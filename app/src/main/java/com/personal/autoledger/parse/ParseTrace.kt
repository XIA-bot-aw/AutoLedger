package com.personal.autoledger.parse

/**
 * 解析过程追踪（纯数据结构，无 IO、无 Android 依赖）。
 *
 * 各解析器在每一步把「通过 / 放弃」的原因写进来：只要某个检查没通过，解析就立即返回 null，
 * 因此 trace 里第一个 passed=false 的步骤就是这次没有生成账目的原因。
 * 调用方传 null 时解析器完全不记录，行为与引入追踪前完全一致。
 *
 * 用途：「解析自检」页展示真实解析链路；排查微信 / 支付宝 / 银行改版导致的解析放弃。
 */
class ParseTrace {

    /** 一个检查步骤：label 为步骤名，passed=false 时 detail 说明放弃原因 */
    data class Step(val label: String, val passed: Boolean, val detail: String = "")

    private val steps = ArrayList<Step>(8)

    fun pass(label: String, detail: String = "") {
        steps.add(Step(label, true, detail))
    }

    fun fail(label: String, detail: String = "") {
        steps.add(Step(label, false, detail))
    }

    fun snapshot(): List<Step> = steps.toList()

    /** 第一个未通过的步骤；全部通过则为 null */
    val blockedStep: Step? get() = steps.firstOrNull { !it.passed }

    /** 全部检查是否通过（等价于解析器返回了非 null 的结果） */
    fun succeeded(): Boolean = blockedStep == null
}
