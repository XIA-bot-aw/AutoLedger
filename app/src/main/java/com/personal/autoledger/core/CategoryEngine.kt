package com.personal.autoledger.core

import com.personal.autoledger.model.Categories
import com.personal.autoledger.model.CategoryRule
import com.personal.autoledger.model.TxType
import com.personal.autoledger.parse.FieldCleaner

/**
 * 纯本地规则分类引擎（纯函数，无 IO）。
 * 匹配优先级：用户自定义商户规则（priority=1） > 内置关键词库（priority=2） > 未命中返回 null（进入待确认）。
 * 同一优先级的规则里：关键词越长越优先；长度相同按规则 id 小的优先，保证结果确定。
 * 收入交易只匹配收入分类，支出交易只匹配支出分类。
 */
object CategoryEngine {

    /** 内置关键词库：数据库首次创建时写入 rules 表（priority = 2），用户可在「关键词库管理」中增删 */
    val BUILTIN: List<Pair<String, String>> = listOf(
        // 餐饮美食
        "餐饮" to Categories.FOOD, "食堂" to Categories.FOOD, "餐厅" to Categories.FOOD, "饭店" to Categories.FOOD,
        "美食" to Categories.FOOD, "咖啡" to Categories.FOOD, "奶茶" to Categories.FOOD, "麦当劳" to Categories.FOOD,
        "肯德基" to Categories.FOOD, "星巴克" to Categories.FOOD, "瑞幸" to Categories.FOOD, "蜜雪冰城" to Categories.FOOD,
        "美团外卖" to Categories.FOOD, "饿了么" to Categories.FOOD, "烧烤" to Categories.FOOD, "火锅" to Categories.FOOD,
        "拉面" to Categories.FOOD, "面馆" to Categories.FOOD, "快餐" to Categories.FOOD, "小吃" to Categories.FOOD,
        "面包" to Categories.FOOD, "蛋糕" to Categories.FOOD, "必胜客" to Categories.FOOD, "汉堡" to Categories.FOOD,
        "早餐" to Categories.FOOD, "午餐" to Categories.FOOD, "晚餐" to Categories.FOOD, "外卖" to Categories.FOOD,
        "零食" to Categories.FOOD, "水果" to Categories.FOOD, "酒楼" to Categories.FOOD, "料理" to Categories.FOOD,
        "寿司" to Categories.FOOD, "披萨" to Categories.FOOD, "茶饮" to Categories.FOOD, "饮品" to Categories.FOOD,
        // 交通出行
        "滴滴" to Categories.TRAFFIC, "出行" to Categories.TRAFFIC, "打车" to Categories.TRAFFIC, "地铁" to Categories.TRAFFIC,
        "公交" to Categories.TRAFFIC, "铁路" to Categories.TRAFFIC, "12306" to Categories.TRAFFIC, "机票" to Categories.TRAFFIC,
        "航空" to Categories.TRAFFIC, "加油" to Categories.TRAFFIC, "石化" to Categories.TRAFFIC, "石油" to Categories.TRAFFIC,
        "停车" to Categories.TRAFFIC, "高速" to Categories.TRAFFIC, "ETC" to Categories.TRAFFIC, "哈啰" to Categories.TRAFFIC,
        "青桔" to Categories.TRAFFIC, "出租车" to Categories.TRAFFIC, "机场" to Categories.TRAFFIC, "火车票" to Categories.TRAFFIC,
        "网约车" to Categories.TRAFFIC, "骑行" to Categories.TRAFFIC, "通行费" to Categories.TRAFFIC, "充电桩" to Categories.TRAFFIC,
        // 购物消费
        "淘宝" to Categories.SHOPPING, "天猫" to Categories.SHOPPING, "京东" to Categories.SHOPPING, "拼多多" to Categories.SHOPPING,
        "超市" to Categories.SHOPPING, "商场" to Categories.SHOPPING, "便利店" to Categories.SHOPPING, "沃尔玛" to Categories.SHOPPING,
        "永辉" to Categories.SHOPPING, "盒马" to Categories.SHOPPING, "山姆" to Categories.SHOPPING, "唯品会" to Categories.SHOPPING,
        "优衣库" to Categories.SHOPPING, "屈臣氏" to Categories.SHOPPING, "眼镜" to Categories.SHOPPING, "美妆" to Categories.SHOPPING,
        "数码" to Categories.SHOPPING, "服饰" to Categories.SHOPPING, "服装" to Categories.SHOPPING, "鞋" to Categories.SHOPPING,
        "箱包" to Categories.SHOPPING, "母婴" to Categories.SHOPPING, "家电" to Categories.SHOPPING, "小米" to Categories.SHOPPING,
        "华为" to Categories.SHOPPING, "得物" to Categories.SHOPPING, "闲鱼" to Categories.SHOPPING, "百货" to Categories.SHOPPING,
        "罗森" to Categories.SHOPPING, "全家" to Categories.SHOPPING, "7-11" to Categories.SHOPPING,
        // 生活缴费
        "电费" to Categories.UTILITIES, "水费" to Categories.UTILITIES, "燃气" to Categories.UTILITIES, "天然气" to Categories.UTILITIES,
        "话费" to Categories.UTILITIES, "流量" to Categories.UTILITIES, "宽带" to Categories.UTILITIES, "国家电网" to Categories.UTILITIES,
        "中国移动" to Categories.UTILITIES, "中国联通" to Categories.UTILITIES, "中国电信" to Categories.UTILITIES,
        "供暖" to Categories.UTILITIES, "缴费" to Categories.UTILITIES, "话费充值" to Categories.UTILITIES,
        // 娱乐休闲
        "电影" to Categories.ENTERTAINMENT, "影院" to Categories.ENTERTAINMENT, "影城" to Categories.ENTERTAINMENT,
        "游戏" to Categories.ENTERTAINMENT, "网吧" to Categories.ENTERTAINMENT, "会员" to Categories.ENTERTAINMENT,
        "腾讯视频" to Categories.ENTERTAINMENT, "爱奇艺" to Categories.ENTERTAINMENT, "优酷" to Categories.ENTERTAINMENT,
        "哔哩哔哩" to Categories.ENTERTAINMENT, "Steam" to Categories.ENTERTAINMENT, "健身" to Categories.ENTERTAINMENT,
        "旅游" to Categories.ENTERTAINMENT, "门票" to Categories.ENTERTAINMENT, "酒店" to Categories.ENTERTAINMENT,
        "KTV" to Categories.ENTERTAINMENT, "景区" to Categories.ENTERTAINMENT, "演出" to Categories.ENTERTAINMENT,
        "书店" to Categories.ENTERTAINMENT, "乐园" to Categories.ENTERTAINMENT, "台球" to Categories.ENTERTAINMENT,
        // 医疗健康
        "医院" to Categories.HEALTH, "药房" to Categories.HEALTH, "药店" to Categories.HEALTH, "大药房" to Categories.HEALTH,
        "诊所" to Categories.HEALTH, "体检" to Categories.HEALTH, "医保" to Categories.HEALTH, "挂号" to Categories.HEALTH,
        "牙科" to Categories.HEALTH, "口腔" to Categories.HEALTH, "眼科" to Categories.HEALTH, "医疗" to Categories.HEALTH,
        "中医" to Categories.HEALTH,
        // 住房物业
        "房租" to Categories.HOUSING, "租金" to Categories.HOUSING, "物业" to Categories.HOUSING, "链家" to Categories.HOUSING,
        "贝壳" to Categories.HOUSING, "自如" to Categories.HOUSING, "民宿" to Categories.HOUSING, "装修" to Categories.HOUSING,
        "家具" to Categories.HOUSING, "家政" to Categories.HOUSING, "地产" to Categories.HOUSING, "公寓" to Categories.HOUSING,
        // 工资收入
        "工资" to Categories.SALARY, "薪资" to Categories.SALARY, "代发" to Categories.SALARY, "奖金" to Categories.SALARY,
        "劳务" to Categories.SALARY, "津贴" to Categories.SALARY, "补贴" to Categories.SALARY,
        // 其他收入
        "退款" to Categories.OTHER_INCOME, "报销" to Categories.OTHER_INCOME, "利息" to Categories.OTHER_INCOME,
        "分红" to Categories.OTHER_INCOME, "收益" to Categories.OTHER_INCOME, "返现" to Categories.OTHER_INCOME
    )

    /**
     * @param merchant 清洗后的商户名
     * @param type 交易类型（决定可用分类集合）
     * @param userRules priority=1 的规则
     * @param builtinRules priority=2 的规则
     * @return 命中的分类；未命中返回 null
     */
    fun classify(
        merchant: String,
        type: TxType,
        userRules: List<CategoryRule>,
        builtinRules: List<CategoryRule>
    ): String? = explain(merchant, type, userRules, builtinRules)?.category

    /**
     * 与 [classify] 完全同源的匹配过程，额外返回命中的关键词与规则来源，
     * 用于「分类规则命中率」复盘：同一条商户只会得到与自动记账一致的结论。
     */
    fun explain(
        merchant: String,
        type: TxType,
        userRules: List<CategoryRule>,
        builtinRules: List<CategoryRule>
    ): CategoryMatch? {
        val name = FieldCleaner.normalizeKeyword(merchant)
        if (name.isEmpty()) return null
        match(name, type, userRules)?.let { return CategoryMatch(it.keyword, it.category, MatchSource.USER) }
        match(name, type, builtinRules)?.let { return CategoryMatch(it.keyword, it.category, MatchSource.BUILTIN) }
        return null
    }

    private fun match(name: String, type: TxType, rules: List<CategoryRule>): CategoryRule? {
        val allowed = Categories.forType(type).toSet()
        return rules.asSequence()
            .filter { it.category in allowed }
            .mapNotNull { rule ->
                val kw = FieldCleaner.normalizeKeyword(rule.keyword)
                if (kw.isEmpty() || !name.contains(kw)) null else Triple(rule, kw.length, rule.id)
            }
            .sortedWith(compareByDescending<Triple<CategoryRule, Int, Long>> { it.second }.thenBy { it.third })
            .map { it.first }
            .firstOrNull()
    }
}

/** 规则来源：用户自定义规则（priority=1）/ 内置关键词库（priority=2） */
enum class MatchSource { USER, BUILTIN }

/** 一次规则匹配的结果：命中的关键词、给出的分类与规则来源 */
data class CategoryMatch(val keyword: String, val category: String, val source: MatchSource)
