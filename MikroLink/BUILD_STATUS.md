# حالة بناء MicroLink Step 9

هذا هو مشروع Step 9 المرفوع حديثاً، ويشمل واجهة تسجيل دخول حقيقية وكود اتصال RouterOS API. لم نخلط معه واجهة Step 8 التوضيحية السابقة؛ ملفات Step 8 محفوظة في `reference/step8-original/` حسب الأرشيف الجديد.

يُبنى APK عبر GitHub Actions على push أو تشغيل يدوي لسير العمل `MicroLink UI APK`. في هذا الـSandbox تعمل معمارية ARM64 ولا يعمل عليها AAPT2 المرفق لـAndroid x86؛ لذلك يتم التجميع والتحقق على عامل GitHub Actions بدلاً من هذا الجهاز. لا يمكن تأكيد اتصال على راوتر حقيقي أو جهاز Android فعلي من هنا.
