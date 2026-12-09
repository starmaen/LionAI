package com.lion.ai.web

/**
 * LION-RESOURCES: بوابة الموارد الديناميكية (مواقع المستخدم + خوادم MCP).
 *
 * المشكلة: قرار «هل نستعمل مواقع المستخدم وخوادم MCP لهذا السؤال؟» كان تابعاً لبوابة كلمات
 * مفتاحية عامة (WebGrounding.shouldSearch: نوع المهمة + كلمات بحث صريحة)، لا لما هو مفهرس فعلاً.
 * فسؤال عادي («من فاز أمس؟»، «شغّل أغنية…»، «ما رأي الحكومة…») في الوضع العام لا يطابق الكلمات،
 * فلا يُلمس الفهرس، ويظهر للمزود كأنه «لا يستعمل المواقع إلا بطلب مباشر».
 *
 * الحل: قرار نقي من الفهرس نفسه. يُصنَّف السؤال بـ [SearchRouter] ثم يُطابَق على:
 *  - اسم/نطاق موقع مفعّل يظهر في السؤال (مطابقة صريحة)،
 *  - موقع مفعّل في تصنيف السؤال (مطابقة بالمجال)،
 *  - وجود خادم MCP مفعّل يخدم هذا المجال (يمرّره المستدعي).
 * وكل ما يضيفه المستخدم لاحقاً يدخل تلقائياً لأنه يُقرأ من الفهرس لا من قائمة ثابتة.
 * لا شبكة ولا اعتماد على أندرويد: قابل للاختبار.
 */
object ResourceRouter {

    enum class Why { NONE, NAMED_SITE, DOMAIN_SITES, MCP_DOMAIN }

    data class Decision(
        val plan: SearchRouter.Plan,
        /** يجب جلب مصادر المواقع/MCP لهذا السؤال حتى لو لم تُطلب الأدوات صراحة. */
        val ground: Boolean,
        val why: Why,
        /** مواقع المستخدم المطابقة بالأولوية (الأقوى أولاً). */
        val sites: List<SiteRegistry.Site>
    ) {
        /** تسميات مختصرة للعرض (شريط الحالة/الشرائح) بلا أسماء مزودين. */
        val labels: List<String> get() = sites.map { it.name.ifBlank { it.domain } }
    }

    /** مجالات تستحق خوادم التوثيق/البحث (MCP) حتى لو كان الفهرس بلا مواقع لها. */
    private val MCP_DOMAINS = setOf(
        SearchRouter.Domain.DEVS, SearchRouter.Domain.APPS,
        SearchRouter.Domain.RESEARCH, SearchRouter.Domain.SCIENCE
    )

    /**
     * @param hasMcpFor هل يوجد خادم MCP مفعّل يخدم المجال المعطى (يحسبه المستدعي من فهرس الخوادم).
     * @param maxSites سقف المواقع المرشّحة (الموجة الأولى).
     */
    fun decide(
        query: String,
        sites: List<SiteRegistry.Site>,
        hasMcpFor: (SearchRouter.Domain) -> Boolean = { false },
        maxSites: Int = 6
    ): Decision {
        val plan = SearchRouter.plan(query)
        val on = SiteRegistry.enabledSites(sites)
        val ordered = SiteRegistry.orderForQuery(on, plan.siteCategories, query)
        val tokens = SearchRouter.norm(query)
            .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 }
        fun named(s: SiteRegistry.Site): Boolean {
            val hay = SearchRouter.norm(s.name + " " + s.domain.substringBefore('.'))
            return tokens.any { hay.contains(it) && it.length >= 4 }
        }
        val namedSites = ordered.filter(::named)
        val domainSites = if (plan.siteCategories.isEmpty()) emptyList()
        else ordered.filter { it.category in plan.siteCategories.map(SiteRegistry::normalizeCategory) }

        val why = when {
            namedSites.isNotEmpty() -> Why.NAMED_SITE
            domainSites.isNotEmpty() -> Why.DOMAIN_SITES
            plan.domain in MCP_DOMAINS && hasMcpFor(plan.domain) -> Why.MCP_DOMAIN
            else -> Why.NONE
        }
        val picked = (namedSites + domainSites).distinctBy { it.url }.take(maxSites)
        return Decision(plan, why != Why.NONE, why, picked)
    }
}
