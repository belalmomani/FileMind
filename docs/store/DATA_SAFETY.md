# إجابات نموذج «Data safety» (Play Console ← App content ← Data safety)

> **الأهم:** يجب أن تطابق الإجابات سياسة الخصوصية والسلوك الفعلي للتطبيق، وPlay يفحص عدم الدقة تلقائياً قبل المراجعة. أدناه أفضل مطابقة لما يفعله FileMind وفق صفحة Start.io الرسمية «Google Play Safety Section – Data Disclosure» (راجعها يوم الإرسال: https://support.start.io/hc/en-us/articles/4413793394962 ). أنت المسؤول عن النموذج.

## 1) الأسئلة العامة
| السؤال | الإجابة |
|---|---|
| Does your app collect or share any of the required user data types? | **Yes** |
| Is all of the user data collected by your app encrypted in transit? | **Yes** (Firebase يستخدم HTTPS. تحقق من Start.io عند الإرسال؛ إن لم يؤكدوا HTTPS لكل الطلبات فأجب No) |
| Do you provide a way for users to request that their data be deleted? | **Yes** — لا توجد حسابات؛ أدخل رابط السياسة https://belalmomani.github.io/FileMind/privacy.html (فيها قسم الحذف والبريد) |

## 2) أنواع البيانات
| الفئة ← النوع | Collected | Shared | اختياري؟ | الغرض (Purposes) |
|---|---|---|---|---|
| Location ← **Approximate location** (مشتق من IP عبر Start.io) | نعم | **نعم** (Start.io) | لا | Advertising or marketing |
| Location ← Precise location | **لا** (التطبيق لا يطلب إذن الموقع) | — | — | — |
| App activity ← **Installed apps** (Start.io عند توفر معرّف الإعلان) | نعم | **نعم** (Start.io) | لا | Advertising or marketing |
| App info and performance ← **Crash logs** و**Diagnostics** | نعم (Start.io: تشخيص SDK؛ وCrashlytics إن فعّلها المستخدم) | **لا** | نعم لـ Crashlytics (يقرره المستخدم) | Analytics, App functionality |
| Device or other IDs ← **Advertising ID** | نعم | **نعم** (Start.io) | لا | Advertising or marketing |
| Device or other IDs ← Firebase installation ID (Crashlytics، اختياري) | نعم | لا | **نعم** | Analytics |
| Photos and videos / Files and docs / Audio / Contacts / Messages / Personal info / Financial / Health | **لا** | — | — | — |

### لماذا لا نُعلن الصور والملفات؟
تعريف Google لـ«الجمع» هو **إرسال البيانات خارج الجهاز**. فهرسة الملفات وتحليل الصور (التشويش/التشابه) وتنظيف واتساب والخزنة تجري **على الجهاز فقط** ولا تُرسَل، فهي ليست «collected». لو تغيّر هذا مستقبلاً (رفع أو نسخ احتياطي سحابي) فحدّث النموذج والسياسة.

### ما لا يُعدّ «مشاركة»
- مزوّد خدمة يعالج البيانات نيابةً عنك (Firebase Crashlytics) لا يُعدّ sharing.
- نقل الملفات إلى حاسوبك أو تطبيق آخر **بأمر المستخدم** لا يُعدّ sharing.

## 3) ممارسات الأمان
- Encrypted in transit: انظر أعلاه.
- «Committed to follow the Play Families Policy»: **لا** (التطبيق غير موجّه للأطفال).
- «Independent security review»: **لا**.

## 4) بعد النشر
أي ميزة جديدة تجمع بيانات (حسابات، سحابة، مواقع، تحليلات) تتطلب تحديث هذا النموذج **قبل** إصدار النسخة الجديدة.
