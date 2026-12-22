# Elephant Android · 동네 한 줄

## 구현 기술

- Kotlin 2.2 · Jetpack Compose · Material 3 · AndroidX ViewModel
- Kotlin Coroutines · `HttpsURLConnection` · JSON / multipart
- Android LocationManager · 시스템 사진 선택기 · ImageDecoder
- Android 10(API 29)+ · Gradle · JDK 17 · JUnit

## 구현 아키텍처

- **화면:** `MainActivity`가 Compose를 띄우고 동네 선택·피드·글쓰기 화면을 연결합니다. `ScreenModel`이 선택 권역, 피드, 초안과 전송 상태를 관리합니다.
- **데이터:** `ScreenModel`은 `Posts` 인터페이스를 통해 데이터를 요청합니다. 기본은 메모리 기반 `DemoPosts`이며, 데모 서버에 연결하면 `HttpsPosts`로 전환합니다. 서버 연동 클라이언트는 구현됐지만 실제 서버 배포나 연동 검증을 뜻하지 않습니다.
- **기기 입력:** 대략적 위치는 기기에서 권역을 추천하는 데만 쓰고, 직접 선택도 지원합니다. 사진을 최대 3장 선택하고, 미리보기에서 순서를 바꾸거나 삭제할 수 있습니다. 메타데이터를 복사하지 않고 이미지마다 JPEG로 다시 인코딩합니다. 피드에서는 좌우로 넘겨 보고 장수를 표시합니다.

## 클래스 다이어그램

```mermaid
classDiagram
    class Posts {
        <<interface>>
        +list(area)
        +create(area, body, attachments)
        +photo(post, index)
    }
    class ScreenModel {
        +refresh()
        +publish()
        +disconnect()
    }
    class Post {
        +id
        +area
        +body
        +imagePaths
    }
    MainActivity --> ScreenModel : 화면 상태와 이벤트
    ScreenModel --> Posts : 데이터 요청
    ScreenModel ..> PostBody : 본문 검증
    DemoPosts ..|> Posts
    HttpsPosts ..|> Posts
    HttpsPosts ..> EndpointPolicy : 요청 주소 검증
    Posts ..> Post : 읽기와 쓰기 결과
    Post --> Area : 게시 권역
```
