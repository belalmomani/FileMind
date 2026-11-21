package com.filemind.smartmanager.ui

/** Shown from Settings > تراخيص. Keep in sync with docs/THIRD_PARTY.md and app/build.gradle.kts. */
object LicensesText {
    const val APACHE = "Licensed under the Apache License, Version 2.0 (the \"License\"); you may not use these files except in compliance with the License. You may obtain a copy of the License at https://www.apache.org/licenses/LICENSE-2.0. Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on an \"AS IS\" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND."

    val TEXT = """
        Apache Commons Compress 1.28.0 (مع commons-io وcommons-lang3) — Apache-2.0
        XZ for Java 1.10 — نطاق عام (Public Domain)
        Junrar 7.5.5 — ترخيص UnRAR: للقراءة والاستخراج فقط؛ التطبيق لا يكتب ملفات RAR
        AndroidX (Compose وMaterial 3 وActivity وLifecycle وDataStore وWorkManager وRoom وDocumentFile) وKotlin Coroutines — Apache-2.0
        Start.io SDK 5.3.0 — ترخيص Start.io (إعلانات)
        Firebase Crashlytics — شروط Google/Firebase (تقارير أعطال اختيارية)

        $APACHE
    """.trimIndent()
}
