# Elephant Android · 동네 한 줄

개인 포트폴리오용 비공개 데모. Kotlin/Compose, Android 10(API 29)+. 첫 실행에서 동네를 고르면 로컬 예시 피드가 열립니다. 서버나 토큰이 없어도 동네 선택, 글쓰기, 사진 한 장 첨부를 확인할 수 있습니다. 로컬 게시물과 사진은 앱 프로세스가 종료되면 사라집니다.

## 실행
1. Android Studio에서 프로젝트를 열고 JDK 17 이상과 Android SDK 36을 선택합니다.
2. 에뮬레이터 또는 기기에서 app을 실행합니다.
3. 단위 테스트와 빌드: **./gradlew :app:testDebugUnitTest :app:assembleDebug**.

## 서버 연결과 보안
- 피드 오른쪽 **데모**에서 신뢰하는 테스트 서버의 HTTPS 원본 주소와 데모 토큰을 입력합니다. 토큰과 연결 주소는 메모리에서만 사용합니다. 종료하면 로컬 데모로 복귀합니다.
- 정확한 좌표는 전송하거나 저장하지 않습니다. 동네 찾기를 눌렀을 때 대략적 위치로 후보만 추천합니다. 위치를 못 쓰는 기기에서도 수동 선택이 됩니다. API 29는 수동 선택을 사용합니다.
- 사진은 OS 선택기로 한 장만 선택하고 메타데이터 없는 JPEG로 다시 인코딩합니다. 실패하면 입력과 기존 첨부가 남습니다. 응답을 못 받으면 피드에서 먼저 게시 여부를 확인합니다.
- 실제 토큰, 서명 파일, 서비스 설정, 회사 자료는 커밋하지 않습니다. 저장소에는 비밀값이 필요 없는 로컬 데모와 테스트만 둡니다.

[공통 API 계약](https://github.com/neulog98/elephant-wiki/blob/main/docs/common-api.md) · [개인 피그마](https://www.figma.com/design/0AslxZ2mwk7kG6HDxwKSow?node-id=5-49)
