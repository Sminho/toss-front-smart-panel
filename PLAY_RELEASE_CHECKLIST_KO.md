# Google Play 공개 출시 준비

## 이 프로젝트에서 준비한 빌드

- `play` 변형: Google Play 제출용. Android 14 이상에서 알람·통화 앱에 한정된 전체 화면 알림 권한을 선언하지 않습니다. 화면이 꺼져 있을 때 모션이 감지되면 알림을 표시하고, 사용자가 알림을 눌러 액자를 엽니다.
- `sideload` 변형: 개인 설치용. Android 14 이상에서는 사용자가 설정에서 전체 화면 알림 권한을 직접 허용하면 모션 감지 시 액자를 자동으로 띄울 수 있습니다.
- 두 변형 모두 카메라 프레임은 모션 판별을 위해 기기 메모리에서만 처리합니다.

## 공개 제출 전에 필요한 작업

1. Google Play Console 개발자 계정을 만들고 신원 및 기기 확인을 완료합니다. 등록비는 1회 미화 25달러입니다.
2. JDK 17, Gradle 8.11.1 이상, Android SDK Platform 36을 준비합니다. Android Gradle Plugin은 API 36을 지원하는 8.9.1을 사용합니다.
3. Android Studio의 **Build > Generate Signed Bundle / APK > Android App Bundle**에서 업로드 키를 생성하고 안전하게 백업합니다. `keystore.properties.example`을 `keystore.properties`로 복사해 실제 키 정보를 넣으면 Gradle release 변형이 이 파일을 사용합니다. 비밀번호나 키 파일을 공개 저장소에 올리지 마세요.
4. 프로젝트 폴더에서 `Build-PlayAab.ps1`을 실행해 Play 제출용 서명 AAB를 만듭니다. 서명 설정이 없으면 스크립트가 중단되므로 실수로 만든 미서명 번들을 제출할 일이 없습니다. `sideload` 변형은 Google Play에 제출하지 않습니다. 결과물은 `app/build/outputs/bundle/playRelease/app-play-release.aab`에 생성됩니다.
5. `app/src/main/assets/privacy-policy-ko.html`을 공개 HTTPS 주소에 게시하고, 그 주소를 Play Console의 개인정보처리방침 URL로 입력합니다. 앱 안 설정에도 개인정보 안내가 들어 있습니다.
6. Play Console의 Data safety, 카메라 및 카메라형 foreground service 선언, 알림, 기기 관리자 화면 잠금 설명, 콘텐츠 등급, 광고 여부, 타깃 사용자, 스토어 등록정보를 실제 동작에 맞게 작성합니다. 카메라가 켜지고 모션 감지가 진행되는 화면을 심사용으로 보여줄 수 있도록 준비합니다.
7. 실제 기기에서 API 33과 가능한 최신 Android에서 카메라 시작/중지, 화면 잠금, 알림 탭, 사진 선택, 빠른 실행, 긴 대기 및 앱 재시작을 확인합니다. 이 안내서는 실기 동작이나 Google 승인을 대신 보증하지 않습니다.
8. 2023년 11월 13일 이후 생성한 개인 개발자 계정은 비공개 테스트에 12명 이상이 14일 연속 참여한 뒤 정식 공개 액세스를 신청해야 합니다. 해당 계정 요건이 없으면 Play Console에 표시되는 절차를 따릅니다.
9. 기존 디버그 APK와 Play 앱의 서명이 다르면 Play 버전 설치 전에 디버그 앱을 삭제해야 할 수 있습니다. 앱을 삭제하면 저장된 사진·타일·카메라 설정이 초기화될 수 있습니다.

## 현재 제한

Play 정책상 이 앱의 자동 전체 화면 깨우기 동작은 제한될 수 있어 `play` 변형은 모션 감지 알림을 탭해야 사진 액자를 엽니다. 자동 전체 화면 동작은 사용자가 별도 권한을 허용할 수 있는 `sideload` 변형에 남겨 두었습니다. Play 제출 전 서비스 권한과 개인정보 고지 내용을 실제 빌드와 대조하세요.
