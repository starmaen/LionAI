# كود التطبيق يُحفظ كاملاً: الأدوات تُستدعى بالتسمية (ToolCallCodec) ولا مجال للمجازفة
-keep class com.lion.ai.** { *; }

# pdfbox-android: يفحص الأصول والخطوط انعكسياً عند التهيئة
-keep class com.tom_roush.** { *; }
-dontwarn com.tom_roush.**

# مراجع صفوف JDK غير متوفرة على أندرويد ضمن pdfbox/commons-compress
-dontwarn java.awt.**
-dontwarn javax.annotation.**
-dontwarn org.apache.commons.compress.**
