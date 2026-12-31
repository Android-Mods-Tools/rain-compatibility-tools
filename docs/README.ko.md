# Rain Compatibility Tools

[日本語](../README.md) · [English](../README.en.md) · 한국어 · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

Rain 시작 시 간헐적으로 발생하는 충돌을 진단하는 Root 앱입니다. 시작 시 Android가 리소스를 반환하지 않은 경우 한 번만 재시도하며, Rain이 백그라운드에서 대기하는 동안 메모리를 회수합니다.

## 지원 환경

- Android 16(API 36) 이상, `arm64-v8a` 전용(Android 17 QPR2 이상 포함). 기본 사용자에서의 Root 권한이 필요하며, 고정된 SDK 상한은 없습니다.
- LSPatch 모듈이 내장된 Rain(`dev.raincord.app`)이 대상입니다. 특정 버전이나 APK 해시에 한정하지 않고, 설치된 APK에서 내장 모듈과 해당 캐시를 식별해 검증합니다.

**Vector에서 Rain으로의 주입은 활성화하지 마세요.** 이 앱은 Rain에 내장된 LSPatch를 사용합니다. 이중 주입 시 시작 과정에서 네이티브 충돌이 반복적으로 발생하는 것이 실기기에서 확인되었습니다.

## 설치 및 업데이트

[GitHub Releases](https://github.com/Android-Mods-Tools/rain-compatibility-tools/releases) 또는 [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager)에서 서명된 APK를 설치하고 업데이트할 수 있습니다. 배포 파일에는 Rain 본체나 그 모듈이 포함되지 않습니다.

1. Rain을 한 번 실행해 내장 모듈 캐시를 생성합니다.
2. Rain Compatibility Tools를 열고 **누락된 리소스 복구**를 켭니다. Root 권한 요청 시 허용해 주세요.
3. 복구는 다음 Rain 자연 실행 시점부터 반영됩니다. Rain 강제 종료나 기기 재부팅은 필요하지 않습니다.

**이 앱을 업데이트한 후**에는 Rain Compatibility Tools를 한 번 열어 주세요. 복구가 켜져 있고 적용된 후크가 이전 버전이면 최신 후크 적용을 시도합니다. 실패할 경우 **재시도**를 탭하거나 앱을 다시 열어 주세요.

**앱을 제거하기 전**에는 복구를 끄거나 Rain의 캐시를 지워 주세요. 복구를 끄면 설치된 Rain APK에서 원래 모듈 캐시를 복원하며, 복원 역시 다음 자연 실행부터 반영됩니다.

Rain의 캐시를 지우면 복구 후크도 제거됩니다. 계속 사용하려면 Rain을 한 번 실행한 뒤 복구를 다시 적용하세요.

## 충돌 보호

Rain 시작 중 **2분 이내에 3회** 충돌이 감지되면, 시작을 보호하기 위해 리소스 복구 및 메모리 회수 후크를 자동으로 일시 중지합니다. `ApplicationExitInfo`를 확인하여 정상적인 프로세스 종료를 충돌로 오탐지하지 않도록 합니다.

- **수동 해제** — 메인 화면에 **충돌 보호로 일시 중지됨**이 표시되면 **충돌 보호 초기화**를 탭합니다. 해제는 다음 자연 실행부터 반영됩니다. 해제 요청만 저장된 경우 Rain이 요청을 읽을 때까지 일시 중지 표시가 남습니다.
- **자동 해제** — 이 앱의 모듈 업데이트, Rain 본체 업데이트 또는 OS 빌드 지문(`Build.FINGERPRINT`) 변경이 감지되면 일시 중지가 자동으로 해제됩니다.

## 복구 및 메모리 회수 범위

- **시작 시 리소스 복구** — Activity의 `Context`를 생성하는 동안 Android가 `Resources`로 `null`을 반환한 경우에만 **같은 메서드를 같은 인자로 한 번만** 다시 호출합니다. 정상 결과를 교체하거나 예외를 성공으로 처리하지 않으며 시스템 공용 `Resources`로 대체하지도 않습니다.
- **백그라운드 메모리 회수** — Rain이 백그라운드로 전환된 지 8초 후 표시 중인 화면이나 창이 없을 때에만 GPU 캐시를 축소하고 Scudo 네이티브 힙의 미사용 영역을 OS에 반환하도록 시도합니다. 통화, 연결, 스크롤 위치 등의 상태는 유지하도록 설계되었습니다.

## 진단 및 개인정보 보호

**진단 보기**에서 현재 진단 로그의 최신 기록을 최대 30건까지 확인할 수 있습니다. 진단 로그는 Rain의 비공개 경로 `files/raincompat/`에 저장되며, 현재 파일과 이전 파일 2개(각 약 32 KB)로 순환합니다.

- 시작 단계, 리소스 재시도 결과, 백그라운드 메모리 회수, 충돌 보호 작동(`crash_guard_blocked`) 및 초기화(`crash_guard_reset`)를 시각·PID와 함께 기록합니다.
- Android가 기록한 이전 Rain 프로세스의 종료 이유·상태 코드·시각·PID도 저장합니다.
- 메시지, 토큰, 화면 내용, 오디오, 스택 트레이스 본문은 저장하지 않습니다.

## 지원 언어

앱은 총 10개 언어를 지원하며, Android 13 이상 OS의 **앱 언어** 설정(`android:localeConfig`)에서 앱별로 표시 언어를 전환할 수 있습니다.

- 日本語 (`ja`)
- English (`en`)
- 한국어 (`ko`)
- 简体中文 (`zh-CN`)
- 繁體中文 (`zh-TW`)
- Русский (`ru`)
- Português (Brasil) (`pt-BR`)
- Bahasa Indonesia (`id`)
- Türkçe (`tr`)
- Español (`es`)

## 테마 및 라이선스 화면

- **Material You** — Material 3(DayNight)를 사용하며, 지원 기기에서는 배경화면에 맞춰 색상을 변경하는 Material You(Dynamic Color)가 기본으로 켜져 있습니다. 메인 화면에서 전환할 수 있으며, 끄거나 미지원 기기에서는 기본 블루 테마를 사용합니다.
- **오픈 소스 라이선스** — 전체 화면 목록에서 앱 본체와 라이브러리를 구분해 표시하고 이름·라이선스·ID로 검색할 수 있습니다. 저작권 고지가 있는 항목에서는 **라이선스 본문**과 **저작권·고지**를 전환해 텍스트를 복사할 수 있습니다.

## Rain에 가해지는 변경 사항

이 앱은 Rain이 `cache/lspatch/dev.raincord.xposed/` 아래에 전개한 모듈 캐시에 소형 Kotlin 후크를 추가합니다. 적용 시 Android 프레임워크의 후크 대상을 기능별로 동적 해석하고, 결과를 기기에 영구 캐시해 페이로드에 내장합니다.

교체 전 Rain APK, 내장 모듈, 현재 캐시의 무결성과 소유자를 확인한 뒤 원자적 이름 변경(atomic rename)으로 교체하며, 알 수 없는 수정이 있는 캐시는 덮어쓰지 않습니다.

설치된 Rain APK, 로그인 정보, 메시지, 시스템 서비스는 변경하지 않으며 상주 서비스나 주기적 폴링도 추가하지 않습니다.

## 현재 한계

- 원래의 간헐적 충돌은 매번 재현되지 않으므로 장기적인 개선율은 확인되지 않았습니다.
- 이전에 관측된 LSPatch / ART 네이티브 충돌은 Java 측 리소스 재시도 범위에 포함되지 않습니다.
- Root 권한을 이용한 캐시 적용·복원 및 동적 후크 해석을 포함해 모든 기기·OS 업데이트·Rain 버전에서의 동작을 보장할 수 없습니다.

## 릴리스 APK 및 빌드 설정

- **SDK 설정** — `minSdk 36`, `targetSdk 37`, `compileSdk 37.2`, Android SDK Build Tools `37.0.0`.
- **경량화** — NDK와 CMake 대상을 `arm64-v8a`로 제한하고, 언어 리소스는 지원하는 10개 언어(`en`, `ja`, `ko`, `zh-rCN`, `zh-rTW`, `ru`, `pt-rBR`, `in`, `tr`, `es`)만 유지합니다. R8 코드 및 리소스 축소를 활성화하고 불필요한 빌드·라이브러리 메타데이터를 제외했습니다.
- **JNI** — Rain 프로세스에서 직접 로드할 수 있도록 JNI 라이브러리는 APK에 비압축으로 저장합니다(`useLegacyPackaging = false`).

## 라이선스 및 개발 자료

이 앱은 [MIT License](../LICENSE)로 배포됩니다.

[개발자 문서](development.md) · [검증 기록](validation.md) · [빌드 환경](build-environment.md)

## 개발 후원하기

이 프로젝트가 도움이 되었다면 [GitHub Sponsors](https://github.com/sponsors/ryuya0124)를 통해 개발을 후원해 주세요.

[![개발 후원하기](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
