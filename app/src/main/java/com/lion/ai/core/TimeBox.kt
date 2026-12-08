package com.lion.ai.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/**
 * سقف زمني صارم للعمليات الشبكية البطيئة (LION-TIMEBOX).
 *
 * سبب الملف: البحث (العام والوسائط) كان يمرّ على مواقع المستخدم تسلسلاً بلا أي مهلة، وكل موقع
 * يجلب 3 صفحات أو أكثر، فيتأخر الجواب دقائق أو لا يصل أبداً. هنا تُطلق كل عملية في نطاق مستقل
 * (لا ينتظره coroutineScope المستدعي)، ويُنتظر نتيجتها بميزانية زمنية؛ وعند انتهاء الميزانية
 * تُعاد القيمة الاحتياطية فوراً بدل تعليق الرد كله على أبطأ موقع.
 */
object TimeBox {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** يطلق العمل فوراً؛ أي فشل يتحول إلى [default] بدل أن يسقط المستدعي. */
    fun <T : Any> start(default: T, block: suspend () -> T): Deferred<T> =
        scope.async { runCatching { block() }.getOrDefault(default) }

    /** ينتظر النتيجة بحد أقصى [budgetMs]؛ عند الانتهاء يلغي العمل ويعيد [fallback]. */
    suspend fun <T : Any> await(job: Deferred<T>, budgetMs: Long, fallback: T): T {
        val value = withTimeoutOrNull(budgetMs.coerceAtLeast(1L)) { job.await() }
        if (value == null) {
            job.cancel()
            return fallback
        }
        return value
    }

    /** المتبقي من ميزانية مشتركة تنتهي عند [endAtMs] (لا يقل عن 1ms). */
    fun remaining(endAtMs: Long): Long = (endAtMs - System.currentTimeMillis()).coerceAtLeast(1L)
}
