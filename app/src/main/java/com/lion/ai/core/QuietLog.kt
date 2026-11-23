package com.lion.ai.core

import android.util.Log

/**
 * توحيد الالتقاط غير المتوقع: كل runCatching يجب أن يترك أثراً في السجل.
 * القاعدة: استخدم orNullLogged بدل getOrNull عندما يكون الفشل داخلياً وغير متوقع
 * ولا يظهر في مخرجات الأداة. أما سلاسل المحاولة البديلة المتعمدة (مصدر A ثم B)
 * فتبقى getOrNull صامتة عمداً لأن فشلها ليس خطأً بل مسار تفضيل.
 */
inline fun <T> Result<T>.orNullLogged(tag: String = "Lion"): T? =
    getOrElse {
        Log.w(tag, "فشل غير متوقع (${it::class.java.simpleName}): ${it.message}", it)
        null
    }
