package com.jianyi.outfit.data.model

/**
 * 今日三卡的只读领域模型。
 *
 * 与天气模型分文件放：这三块是「今日」域，字段会随内容源演进而天气域不会，
 * 混在 Models.kt 里会让两个互不相干的变更理由抢同一个文件。
 *
 * 来源文案只以各模型 companion 里的 SOURCE_LABEL 常量暴露、由 UI 直接读，
 * 不进构造参数 —— 没有构造位点能塞进自编或错配的文案，
 * 「不把估算包装成官方数据」这条规矩由编译器而非纪律保证。
 */

/**
 * 农历黄历一日。
 *
 * [ganzhiYear]、[duty]、[chongSha] 当前**不被 `AlmanacCard` 渲染**，只由引擎产出并被单测消费：
 * 卡面已有农历整写、干支纪日、生肖、节气、宜忌、月相，再排建除与冲煞会把 12–14sp 的小字挤成一坨。
 * 留着它们是因为展开态与节气专题是已定的下一步；删掉就得把冲煞那套非平凡算法的锚点核对重做一遍。
 * 改这三个字段时请连同 `AlmanacEngineTest` 一起改——否则唯一的用户可见反馈是零。
 */
data class AlmanacDay(
    /** 农历日期整写，形如「农历丙午年八月廿五」；必须含月名，不能是裸日名（LunarDay.getName() 只有日名） */
    val lunarDateText: String,
    /** 年柱干支，按春节换年（Ruling 14）；卡面不显示，农历整写里已含同年柱 */
    val ganzhiYear: String,
    val ganzhiDay: String,
    val zodiac: String,
    /** 当日节气名；非节气日取 null，UI 侧不显示该字段而非写"无" */
    val jieqi: String?,
    /** 宜。已截断到展示上限 */
    val recommends: List<String>,
    /** 忌。已截断到展示上限 */
    val avoids: List<String>,
    /** 建除十二值，如「收」「开」（2026-10-12 实测「收」） */
    val duty: String,
    /** 冲煞描述，形如「冲牛(癸丑)煞西」（2026-10-12 实测值） */
    val chongSha: String,
    /** 值神（黄道黑道十二神）之名，如「朱雀」「金匮」（2026-10-12 实测「朱雀」） */
    val twelveStar: String,
    /** 当日属黄道还是黑道，取值为「黄道」/「黑道」（2026-10-12 实测「黑道」） */
    val ecliptic: String,
    /** 二十八宿之名，单字，如「张」「翼」（2026-10-12 实测「张」） */
    val twentyEightStar: String,
    /** 二十八宿的吉凶，取值为「吉」/「凶」（2026-10-12 实测「吉」，10-13 实测「凶」） */
    val twentyEightStarLuck: String,
    /** 吉神方位，如「南」「北」（2026-10-12 实测「南」） */
    val jupiterDirection: String,
    /** 胎神占方，如「占门厕 外正东」（2026-10-12 实测值，中间那个空格是原样） */
    val fetusDay: String,
    /** 月相，如「朔」「望」 */
    val moonPhase: String,
    val festival: String?
) {
    companion object {
        /** 宜/忌各最多展示几项。黄历原文动辄十余项，全铺与极简调性冲突 */
        const val TABOO_DISPLAY_LIMIT = 3

        const val SOURCE_LABEL = "按传统历法推算"
    }
}

/** 历史上的今天单条事件 */
data class HistoricalEvent(
    /**
     * 年份；公元前用**负数**（-106 = 公元前 106 年），UI 侧据此转「公元前 N」。
     *
     * 数据集当前最老是 -106，没有 0 年条目；若将来补进 0，卡片会渲染成「公元前0」，
     * 那时要一并改这里的换算而不是只加数据。
     */
    val year: Int,
    /** 事件描述，本项目独立撰写（见 spec 3.2） */
    val summary: String,
    /** 1=事件 2=出生 3=逝世 */
    val type: Int
) {
    companion object {
        /**
         * 来源文案。
         *
         * 2026-12-09 的核实结果：1098 条 / 366 天全覆盖，与百度百科「历史上的今天」
         * 全年数据交叉核对 —— 389 条同日同年份有旁证；另找出 3 条「内容出现在相邻日」
         * 的疑似日期错位，逐条查证后确认**本地这 3 条更准**（尼克松 8/9 宣布辞职、
         * 自由女神像 6/17 运抵纽约、墨索里尼 10/30 获授权），百科那三条日期偏了 1–2 天。
         *
         * 但「有旁证」不等于「逐条核实过内容」：389 条只是年份与日期对得上，
         * 没有人肉复核过每条描述的准确性。所以文案只说「已交叉核对」，不说「已核实」。
         */
        const val SOURCE_LABEL = "史料整理，已交叉核对"
        const val PER_DAY_LIMIT = 3
    }
}

/** 星座运势一日 */
data class Horoscope(
    /** 星座名，两位短名（`tyme4kt` 原样给「天秤」），展示时由 UI 补「座」后缀 */
    val constellation: String,
    val overall: String,
    val love: String,
    val career: String,
    val wealth: String,
    val luckyColor: String,
    val luckyNumber: Int,
    /** 本星座区间，形如「9月23日–10月23日」；由 tyme4kt 的星座边界扫出，与该卡当天显示的星座自洽 */
    val signWindow: String,
    /** 是否按用户填的生日指定（true 时卡片标注「我的星座」；false 表示展示的是当天太阳所在的星座） */
    val isMine: Boolean
) {
    companion object {
        /**
         * 来源文案。
         *
         * 这张卡要分两半看，所以文案只否认「预测」那半：
         *
         * - **星座名与区间是准的**：由 tyme4kt 按公历日期算出，12 个区间与边界日
         *   （3/20 双鱼、3/21 白羊 … 10/23 天秤、10/24 天蝎）2026-12-09 逐个核对无误。
         * - **运势文案是自撰的娱乐内容**：本地池按「星座序号 × 31 + 年内日序」取，
         *   同一天同星座结果固定，但不存在任何预测依据，也永远不会「变准」。
         */
        const val SOURCE_LABEL = "娱乐内容，非预测"
    }
}
