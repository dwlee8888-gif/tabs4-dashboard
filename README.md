# Galaxy Tab S4 Dashboard

갤럭시탭 S4에서 뉴스와 날씨를 한눈에 보는 브리핑 대시보드입니다. 웹 버전과 Android WebView 앱 소스를 함께 담았습니다.

## 웹에서 실행

Node.js가 설치된 환경에서 저장소를 내려받고, 저장소 폴더에서 `node server.cjs`를 실행한 뒤 브라우저에서 `http://localhost:8080`을 엽니다. 로컬 개발용 서버이므로 인터넷에 직접 노출하지 마세요.

## Android 소스

[`android/`](android/)에 매니페스트와 Java 소스가 있습니다. 공용 화면은 루트의 `index.html`입니다. APK, 빌드 결과물, 서명 파일은 포함하지 않습니다.
