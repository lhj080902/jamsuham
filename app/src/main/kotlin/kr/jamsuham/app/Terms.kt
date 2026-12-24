package kr.jamsuham.app

import android.content.Context

/**
 * 이용 약관 동의. 동의하기 전에는 첫 화면([StartActivity]) 말고는 쓸 수 없다 ([BaseActivity] 가 화면을 만들 때마다 확인).
 * 동의 버전 하나([VERSION])가 이용 약관과 개인정보처리방침을 함께 덮는다 — 둘 중 하나가 크게 바뀌면 올려서 다시 동의를 받는다.
 *
 * 검사는 화면에만 둔다: 업데이트·재부팅 때 이어서 시작되는 잠수와 전에 넣어 둔 자동 명령어는 동의 전에도 돈다
 * (서비스에서 막으면 업데이트한 밤에 잠수가 말없이 멈춘다). 새로 설치한 사람은 화면을 거쳐야만 잠수를 시작할 수 있다.
 */
object Terms {
    const val VERSION = 1

    const val PREFS = "jamsuham_settings"
    const val KEY = "terms_accepted"

    /** 앱 언어에 맞는 약관 문서 (assets/legal/) */
    val file: String get() = if (AppSettings.english) "terms-en.md" else "terms.md"

    fun accepted(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY, 0) >= VERSION

    fun accept(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY, VERSION).apply()
}
