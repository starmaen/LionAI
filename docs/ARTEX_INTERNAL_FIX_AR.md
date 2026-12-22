# إصلاح توقّف ARTEX في الوضع الداخلي (ديسمبر 2026)

## الشكوى
عند الضغط على «تشغيل» في بطاقة ARTEX بالوضع الداخلي تبقى البطاقة على
`initdb: selecting dynamic shared memory implementation ... mmap` دقائق ثم نصف ساعة،
ثم تعود «متوقف» بلا تشغيل — مع أن ARTEX عمل كتجربة داخل تطبيق Termux خارج LionAI.

## الجذر (مؤكَّد من الكود والسجل)
1. `TermuxEnv` يشغّل كل شيء عبر proot **بلا علم `--sysvipc`**.
   نواة أندرويد لا تنفّذ SysV IPC (`shmget`/`semget`/`semop`). `initdb` يحتاجها في مرحلة
   فحص الإعدادات، فيقف عند سطر shared memory إلى ما لا نهاية بلا رسالة خطأ.
   - https://github.com/termux/termux-packages/issues/23141 (نفس التعليق عند نفس السطر)
   - https://github.com/nix-community/nix-on-droid/issues/114 (الحل: `--sysvipc`)
2. حتى مع `--sysvipc`، محاكاة الذاكرة المشتركة في proot تستخدم `libandroid-shmem`، وفيه
   تعليق معروف عند إعادة استخدام مفتاح بعد `IPC_RMID` — وهو ما يفعله `initdb` أثناء الفحص.
   الحل المعلن: `PROOT_DONT_SHARE_LIBANDROID_SHMEM=1` ليستعمل proot جدوله الداخلي.
   - https://github.com/termux/libandroid-shmem/issues/23
3. كانت مهلة `initdb` 20 دقيقة كاملة، فلا يعرف المستخدم سبب الانتظار ولا يرى أي تقدّم.

## الإصلاح
- `TermuxEnv`:
  - `termuxProotFlags(sysvipc)` يضيف `--sysvipc` (دالة نقية مُختبَرة).
  - `sysvipcSupported(context)`: فحص مرة واحدة من نص `proot --help` ثم تخزين النتيجة؛
    إن كان البناء المضمّن قديماً لا يدعم العلم فلا يُمرَّر ولا يتعطل أي أمر آخر.
  - `start()` يضبط `PROOT_DONT_SHARE_LIBANDROID_SHMEM=1`.
  - `run(..., stallSec)`: سقف صمت؛ إن لم تصل أي مخرجات للمدة المحددة تُنهى العملية
    ويُذكر ذلك في الخرج، بدل انتظار المهلة الكاملة.
- `ArtexLocal`:
  - رفض فوري ورسالة واضحة إن كان proot لا يدعم `--sysvipc` (بدل التعليق 20 دقيقة).
  - `initdb`: مهلة 15 دقيقة + سقف صمت 4 دقائق، ورسالة فشل تشرح سبب shared memory وتقترح
    «Termux الخارجي».
  - `pg_ctl start`: حذف `postmaster.pid` القديم وإعادة محاولة واحدة (قفل من تشغيل أُنهي بالقوة
    كان يمنع كل محاولة تالية).
- `LocalEnvTab`: تنبيه ظاهر في البطاقة إن كان proot لا يدعم SysV IPC.

## التحقق
- `TermuxEnvTest.prootFlagsCarrySysvipcForPostgres` يغطي بناء الأعلام.
- تأكيد أن proot الذي يجلبه `scripts/fetch-proot.sh` (5.1.107.105 من مستودع Termux) يحتوي
  خيار `--sysvipc` وقراءة `PROOT_DONT_SHARE_LIBANDROID_SHMEM` (فحص نصوص الملف التنفيذي).
- **لم يُجرَّب التشغيل على جهاز أندرويد هنا.** البوابة النهائية: GitHub Actions ثم تجربة APK.
