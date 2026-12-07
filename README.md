# Toss Smart Panel

토스 프론트 PLF01WH 같은 Android 기반 스마트 디스플레이를 전자액자와 큰 버튼 런처로 쓰기 위한 앱입니다.

## 기능

- 화면이 켜져 있으면 카메라를 쓰지 않고 사진 전자액자를 표시
- 화면이 꺼져 있는 동안에만 카메라로 움직임을 감지해 화면을 다시 켭니다
- 전자액자를 터치하면 선택한 앱을 큰 타일(2·4·6·8개)로 띄워 바로 실행
- 사용자가 선택한 사진을 지정한 간격으로 표시
- 카메라 자동 선택 또는 ID 직접 선택, 지속 알림의 감지 중지 버튼, 앱 안 개인정보 안내
- 대시보드와 분리된 설정 화면에서 각 항목을 개별 변경
- 항상 켜짐 모드: 카메라를 쓰지 않고 화면을 켜 둔 상태로 전자액자 표시
- 키오스크 결제 데모: 상품을 담아 주문 내역에서 수량을 편집하고, 신용카드(IC·MS) 감지로 결제 흐름을 진행

카메라는 화면이 꺼진 동안에만 동작하며, 화면이 켜져 있을 때는 카메라·모션·얼굴 인식을 사용하지 않습니다. 영상 프레임은 기기 메모리에서 분석하며 저장하거나 네트워크로 보내지 않습니다. 사진 위치와 선택한 앱 정보는 기기 안의 앱 설정에 보관합니다.

## 키오스크 결제 데모

대시보드의 **키오스크 결제 데모**에서 실행합니다.

- 상품 편집: 상품명·가격·이미지를 추가/삭제 (설정은 기기에 저장됩니다)
- 주문: 상품 타일을 누르면 수량이 늘고(×N 배지), 하단에서 합계와 개수를 확인합니다
- 주문 내역: 담은 상품 목록을 보면서 `−`/`+`로 수량을 편집합니다. 수량을 0으로 줄이면 목록에서 빠집니다
- 결제 수단: 신용카드(IC·MS 카드)
- 카드가 감지되면 비프음과 함께 처리 중 화면으로 넘어가고, 완료 후 결제 기록(일시·수단·금액·결과만)을 남깁니다

카드 번호·트랙 등 카드 정보는 읽거나 저장하지 않습니다. 아래 카드 리더 모듈의 **감지 신호만** 사용합니다.

## 카드 리더 모듈 (Magisk)

앱 단독으로는 카드 리더에 접근할 수 없어(SELinux), 루트 헬퍼 모듈이 SP 리더 칩과 직접 통신해 감지 신호를 앱에 파일로 전달합니다.

- 설치 파일: [`modules/plf-card-detect.zip`](modules/plf-card-detect.zip)
  (Magisk 앱 → 모듈 → 저장소에서 설치 → `plf-card-detect.zip` 선택 후 재부팅)
- 소스: [`modules/plf-card-detect/`](modules/plf-card-detect) (`service.sh` 데몬)
- IC 카드: `GetCardStatus(SCC0)` 폴링으로 꼽힘/빠짐 감지
- MS 카드: `MagStripRead` 폴링 응답의 상태/길이로 스와이프 감지 (트랙 원문은 저장하지 않음)
- `SunmiPayHardwareService`는 사용하지 않습니다. 프로토콜 분석 내용은
  [`docs/card-reader-protocol.md`](docs/card-reader-protocol.md)를 참고하세요.

## 카드 리더 진단 앱 (별도)

[`plf-card-diag/`](plf-card-diag) 는 스마트 패널과 별도로 동작하는 진단용 앱입니다.
IC 있음/없음 상태와 MS 읽기 진단 정보(반환 코드, 트랙 길이 등)만 표시하며 카드 원문 데이터는 표시하지 않습니다.

```powershell
cd plf-card-diag
# (최초 1회) local.properties에 sdk.dir을 본인 Android SDK 경로로 설정
.\gradlew.bat assembleDebug
```

## 빌드 환경

- JDK 17
- Android SDK Platform 36
- Gradle Wrapper 8.11.1
- Android Gradle Plugin 8.9.1

이 프로젝트는 `minSdk 26`, `targetSdk 36`을 사용합니다. Android 16 SDK로 빌드할 수 있지만 실제 기기의 카메라·절전 동작은 대상 기기에서 별도로 확인해야 합니다.

## 빌드 변형

### 개인 설치용

```powershell
.\gradlew.bat assembleSideloadDebug
```

Android 14 이상에서는 `설정 > 잠금화면 자동 표시 권한`에서 전체 화면 알림을 허용해야 잠금화면에서 액자를 자동으로 띄울 수 있습니다. 기기와 OS 설정에 따라 자동 시작 동작이 제한될 수 있습니다.

### Google Play 제출용

Play 정책에 맞춰 전체 화면 알림 권한을 선언하지 않습니다. 화면이 꺼진 상태에서 움직임이 감지되면 알림을 표시하고, 사용자가 눌러 액자를 엽니다.

1. `keystore.properties.example`을 `keystore.properties`로 복사합니다.
2. 본인의 업로드 키 파일과 비밀번호 정보를 입력하고 키를 별도로 안전하게 백업합니다.
3. `Build-PlayAab.ps1`을 실행합니다.

```powershell
.\Build-PlayAab.ps1
```

서명된 번들은 `app/build/outputs/bundle/playRelease/app-play-release.aab`에 생성됩니다. 업로드 키와 비밀번호 파일은 저장소에 올리지 마세요.

## 공개 출시 전

Play Console에 개인정보처리방침 주소와 Data safety 정보를 등록하고, 카메라형 foreground service 사용을 설명해야 합니다. 개인정보 안내 문서는 [`app/src/main/assets/privacy-policy-ko.html`](app/src/main/assets/privacy-policy-ko.html)입니다. 이를 공개 HTTPS 주소에 게시하고 앱의 실제 동작과 일치하는지 확인하세요. 계정 유형에 따라 비공개 테스트 참여 요건도 적용될 수 있습니다.

자세한 준비 항목은 [`PLAY_RELEASE_CHECKLIST_KO.md`](PLAY_RELEASE_CHECKLIST_KO.md)를 참고하세요.
