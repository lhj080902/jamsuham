package kr.jamsuham.app

/**
 * Play 판: Google Play 정책에 맞춘다.
 * 스스로 APK 를 받아 설치하지 않고 Google Play 의 앱 안 업데이트로 알린다(PlayUpdate), 배터리 최적화 예외는 설정 화면 안내만, 프리미엄 테스트 토글 없음.
 */
object Flavor {
    const val PLAY = true
}
