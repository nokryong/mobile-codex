# Mobile Codex

[English](README.md) · **한국어**

Android에서 Codex로 프로젝트를 열고 Claude·Gemini와 함께 작업하세요. 파일을 편집하고 Git 변경 내용을 검토하는 데 필요한 Codex 앱 서버, Git, Python, Node.js가 APK에 들어 있습니다. 별도의 PC 서버나 Termux 앱을 설치할 필요가 없습니다.

**0.6.4** · ARM64 · Android 10 이상 · 제작 [nokryong](https://github.com/nokryong)

[APK 다운로드](https://github.com/nokryong/mobile-codex/releases/latest) · [0.6.4 릴리즈 노트](docs/releases/0.6.4.md#한국어) · [빌드 기록](https://github.com/nokryong/mobile-codex/actions/workflows/android.yml) · [문제 신고](https://github.com/nokryong/mobile-codex/issues)

> Mobile Codex는 독립 개발한 클라이언트입니다. OpenAI가 배포하는 공식 앱이 아닙니다. Codex에 요청하려면 인터넷 연결과 사용 권한이 있는 계정이 필요합니다. 파일 작업과 셸 명령은 Android 기기에서 실행합니다.

## 0.6.4의 새로운 기능

짧은 Codex 요청이 시간 초과되면 대기 목록에서 바로 정리하고, 오류 신고에는 실제 대기 시간을 기록합니다. 빈 메시지, 글자 수 초과, 이미 사라진 멘션 파일은 기존과 같은 안내를 표시하되 실제 입출력 오류 신고를 덮어쓰지 않습니다.

## 0.6.3의 새로운 기능

파일 형식·용량 제한이나 화면을 바꾼 뒤 도착한 이전 요청은 기존처럼 안내하되, 앞서 기록한 오류 신고를 덮어쓰지 않습니다. Codex 연결이 끊기면 일반 입출력 오류와 구분해 기록합니다.

## 0.6.2의 새로운 기능

채팅과 사이드바, 파일 탐색, 도구 메뉴가 CodePet 데스크톱과 같은 색상과 모양을 사용합니다. **설정 → 일반**에서 시스템·라이트·다크 테마를 미리 보고 선택하세요. [화면 미리보기](docs/ui-design-system.md)

## 0.6.1의 새로운 기능

**프로젝트 추가 → 내장 저장소 루트 연결**에서 여러 폴더를 한 프로젝트로 열 수 있습니다. 빈 폴더를 지울 때 파일 도구가 삭제 직전까지 폴더가 비어 있는지 확인합니다.

## 0.6.0의 새로운 기능

<p>
  <img width="32%" alt="저장한 메시지와 메모에서 검색어를 표시한 화면" src="docs/images/0.6.0/ko-saved.png" />
  <img width="32%" alt="Git 변경 전후를 나란히 놓고 바뀐 글자를 강조한 화면" src="docs/images/0.6.0/ko-review.png" />
  <img width="32%" alt="이 기기의 에이전트별 월간 호출 수 비교" src="docs/images/0.6.0/ko-summary.png" />
</p>

*앱에 포함된 화면을 예시 프로젝트와 가상 활동 기록으로 재현했습니다.*

- **지난 결정 찾기** — 오래된 대화에서 원문으로 바로 이동하고 책갈피 메모를 초안에 인용하세요. 자주 쓰는 대화는 고정하고 끝난 대화는 보관할 수 있습니다.
- **다음 작업 조정하기** — 그룹 대기열을 잠시 멈춰 메시지나 순서를 바꿀 수 있습니다. 답변 위 참가자 이름을 누르면 쓰고 있던 초안 앞에 멘션을 붙입니다.
- **코드 검토하기** — 파일 본문 검색으로 원하는 줄을 열고, 변경 전후를 나란히 비교하세요. 터미널 출력에서도 테스트 결과를 다시 찾을 수 있습니다.
- **진행 상황 확인하기** — 한 대화의 호출과 도구 작업을 골라 보거나 기기 전체의 활동을 주간·월간 단위로 비교할 수 있습니다.

에이전트가 답하는 중 대화 이름을 바꾸면 답변 뒷부분이 저장되지 않던 문제도 고쳤습니다. [CodePet](https://github.com/nokryong/CodePet)의 기능을 모바일에 맞게 적용한 과정과 범위는 [검토 기록](docs/codepet-review-0.6.0.md)에 정리했습니다.

## 설치와 업데이트

1. **Android 10 이상 ARM64 기기**에서 Android System WebView를 최신 상태로 준비하세요. [공식 릴리즈](https://github.com/nokryong/mobile-codex/releases/latest)에서 이름이 `-arm64.apk`로 끝나는 파일을 받으세요.
2. 파일을 직접 검증하려면 같은 이름의 `.apk.sha256` 파일도 받으세요. 같은 폴더에서 `sha256sum -c mobile-codex-0.6.4-arm64.apk.sha256`을 실행하거나, PowerShell에서 `Get-FileHash .\mobile-codex-0.6.4-arm64.apk -Algorithm SHA256` 결과를 공개된 값과 비교하세요.
3. APK를 열고 Android 설치 안내를 따르세요. 파일을 여는 앱에 이 출처의 설치 권한이 필요할 수 있습니다. 기기 보호 기능은 켜 두세요. 설치가 차단되거나 서명이 다르다는 안내가 나오면 파일 출처와 기존 앱의 배포 경로를 먼저 확인하세요.

**이미 설치했다면 기존 앱을 유지한 채 업데이트하세요.** 앱을 지우면 내부 대화, 로그인 정보, 복구 사본도 삭제됩니다. 0.5.2부터 공식 저장소를 쓸 때 앱을 열거나 돌아오면 최대 6시간에 한 번 새 버전을 확인합니다. 요금이 부과되지 않는 Wi-Fi에서만 미리 받습니다. 다른 저장소는 직접 확인하세요. **설정 → 업데이트**에서 확인·다운로드·취소·릴리즈 노트 보기를 할 수 있습니다. 설치는 Android 화면에서 직접 승인합니다.

앱은 패키지, 버전, SHA-256, 서명 인증서를 검증합니다. 예전 테스트 빌드는 서명키가 달라 업데이트가 어려울 수 있습니다. 0.1.7부터 앱 ID는 `dev.mobilecodex.app`입니다. [업데이트와 서명 안내](docs/app-updates.md)를 참고하세요.

## 프로젝트 시작하기

1. **ChatGPT 계정 연결**을 누르고 브라우저에서 기기 로그인을 마칩니다. 이미 저장한 대화는 오프라인에서도 열 수 있습니다.
2. 앱 전용 Codex 폴더에서 **일반 대화**를 시작하거나 **프로젝트 추가**로 작업할 폴더를 선택합니다. 프로젝트를 펼치면 대화 목록이 보입니다. 접근 권한이 만료되면 폴더를 다시 연결하세요. 프로젝트 연결을 해제하면 대화는 일반 대화로 옮겨지고 폴더는 유지됩니다.
   - 휴대폰의 여러 폴더를 한 번에 정리하려면 **프로젝트 추가 → 내장 저장소 루트 연결**을 선택하세요. 기기 파일 접근을 허용한 뒤 다시 선택하고 연결을 확인하세요. 에이전트가 공유 저장소의 개인 파일까지 읽거나 변경할 수 있습니다. Android가 보호하는 다른 앱의 비공개 폴더 등에는 접근할 수 없습니다.
3. 모델, 추론 강도, 파일 접근 범위, 승인 방식을 고릅니다. 공유 저장소에서 셸을 사용하려면 **설정 → 도구 → 기기 파일 접근 허용**을 확인하고 작업에 필요한 권한만 부여하세요.
4. **+**로 첨부와 초대를 열고, `@`로 참가자·파일·앱을, `$`로 스킬을 선택합니다. **설정 → 일반 → 언어**는 화면 문구만 바꾸고 대화와 파일 내용은 그대로 둡니다.

왼쪽 아래 한도 표시를 누르면 **설정 → 계정**이 열립니다. ChatGPT 인증 정보는 계정별로 앱 비공개 저장소에 보관합니다. **이 기기에 저장한 대화 목록은 계정 간에 공유되며 로그아웃 후에도 열 수 있습니다.** 계정 전환으로 로컬 대화가 분리되지는 않습니다. 로그인 오류를 신고할 때는 공개 GitHub 이슈로 보낼 내용을 먼저 확인하세요.

## 대화 활용하기

| 하려는 일 | 사용 방법 |
| --- | --- |
| 결정한 내용 다시 찾기 | 사이드바 **대화 검색**이나 `Ctrl/Cmd+K`로 제목·본문·메모를 찾습니다. 프로젝트와 대화로 범위를 좁히거나, 결과를 열어 앞뒤 문맥을 읽은 뒤 검색 결과나 최신 답변으로 돌아갑니다. |
| 메모 남기기 | 메시지 아래 책갈피를 누른 후 **대화 검색 → 저장됨 → 메모 추가**를 선택합니다. 개인 메모는 직접 인용해 보내기 전까지 기기에만 남습니다. 인용에는 앞부분 2,000자까지 사용합니다. |
| 할 일 이어가기 | 저장한 메시지에서 **할 일 추가**를 선택하세요. 사이드바의 **할 일**을 누르면 남은 항목만 모아 볼 수 있습니다. **완료 표시**를 눌러도 책갈피와 메모는 남습니다. 대화를 보관하면 관련 할 일도 함께 숨겨집니다. |
| 대화 정리 | 대화의 **⋯** 메뉴에서 이름 변경, 분기, 고정, 보관, 내보내기를 선택합니다. **보관**은 **대화 검색 → 보관함**에서 되돌릴 수 있습니다. 삭제하면 연결 시 Codex 원본도 삭제될 수 있습니다. |
| 대화 내보내기 | **Markdown으로 내보내기**를 누르고 Android에서 저장 위치를 고릅니다. 전체 본문, 화자, 기록된 시각, 첨부 파일 이름이 포함됩니다. 메모와 첨부 파일 원본, 앱이 별도로 저장한 인증 정보는 제외합니다. 공유 전 본문 안의 민감한 내용은 확인하세요. |
| 다음 작업 조정 | 그룹이 답하는 중 텍스트를 대기열에 넣을 수 있습니다. 일시 중지한 뒤 입력창 위 건수를 눌러 편집하거나 순서를 바꾸고, 준비되면 다시 실행하세요. 전송 여부가 불확실한 메시지는 확인한 뒤 다시 보내세요. |
| 실행 내역 확인 | **도구 → 작업 기록**에서 에이전트 호출과 대화를 열어 둔 동안의 도구 작업을 검색합니다. 새로 기록한 호출에서 답변으로 이동하거나 **기기 통계**로 최근 7일과 직전 7일 또는 이번 달과 지난달 같은 기간을 비교할 수 있습니다. |

활동 통계는 이 기기의 모든 계정에서 보관함을 포함해 대화별 최근 200건까지 집계합니다. 동시에 실행한 작업의 시간은 합산됩니다. 결제 토큰 수나 공급자별 남은 한도는 이 수치로 알 수 없습니다.

### 에이전트 초대

**+ → 에이전트 초대**에서 Claude나 Gemini(Antigravity)를 추가합니다. 초대한 에이전트는 지금까지의 대화를 읽습니다. 멘션이 없으면 함께 답하고, `@codex`, `@claude`, `@gemini`, `@all`로 대상을 지정할 수도 있습니다. 인용문이나 코드 블록에 들어 있는 멘션은 호출 대상을 정할 때 제외합니다.

상단 **참가자**에서 각 모델과 추론 강도, 권한을 정합니다. 프로젝트 변경 작업은 한 참가자씩 수행합니다. **중지**를 누르면 진행 중인 그룹 응답과 대기 호출을 취소합니다. Claude·Antigravity는 선택 설치하는 Linux 환경을 켠 뒤 **설정 → 계정**에서 CLI를 설치하고 로그인하세요. 공급자가 지원하는 옵션만 쓸 수 있습니다. 자세한 내용은 [에이전트 초대 안내](docs/invited-agents.md)를 참고하세요.

### 빠른 조작과 설정

휴대폰 왼쪽 가장자리에서 오른쪽으로 쓸거나 `Ctrl/Cmd+B`를 눌러 사이드바를 엽니다. `Ctrl/Cmd+Shift+O`는 새 대화를 열고, 입력란 밖에서 `/`를 누르면 입력창으로 이동합니다. 지원하는 모델에서는 번개 버튼으로 Fast를 선택할 수 있습니다. 공급자별 기본값, 별칭, 호환되는 로컬 모델 프로필도 설정할 수 있습니다. 홈 화면에는 [사용량 위젯](docs/usage-widgets.md)을 추가할 수 있습니다.

## 파일, 코드와 도구

- **검색과 편집** — **파일**에서 이름이나 `src/sync.js` 같은 상대 경로를 입력하세요. **파일 내용**에서 검색을 누르면 선택한 작업공간에서 256 KiB 이하의 지원되는 UTF-8 파일을 찾습니다. 결과를 누르면 해당 줄이 열립니다. 파일이 바뀌었거나 초안이 있으면 이전 검색 위치로 자동 이동하지 않습니다.
- **검색 범위** — 일반적인 의존성·빌드·메타데이터 폴더와 일부 설정 파일은 건너뜁니다. 한 번에 최대 3,000개 항목, 읽은 파일 12 MiB, 일치한 줄 100개까지 확인합니다. 파일을 읽는 사이에 45초 제한을 검사합니다. 문서 제공자의 응답이 늦으면 더 걸릴 수 있습니다. 편집기는 UTF-8 파일을 1 MiB까지 지원합니다.
- **변경 사항 검토** — **도구 → 변경 사항**에서 Git HEAD와 현재 파일을 한 줄씩 또는 나란히 비교합니다. 변경 줄 번호를 누르면 코멘트를 초안에 추가합니다. 구간별로 스테이징·해제·되돌리기를 검토할 수 있습니다. 프로젝트 메뉴에서는 등록한 빈 폴더에 Git Worktree를 만들 수 있습니다.
- **Worktree 비교** — 같은 저장소에 연결된 두 로컬 폴더를 프로젝트로 등록한 뒤 원본에서 **변경 사항 → 비교 대상**을 여세요. 원본의 HEAD와 상대 폴더의 작업 파일을 비교합니다. 원본에서도 수정한 경로가 표시되면 양쪽 내용을 확인하세요. 같은 파일을 수정해도 병합 충돌이 생기지 않을 수 있습니다. 이 화면에서는 파일과 스테이징을 바꾸지 않습니다.
- **코드와 출력 읽기** — 코드 블록의 자동 줄바꿈을 켜도 복사한 원문은 그대로입니다. 편집기와 터미널에서 `Ctrl/Cmd+F`로 검색하고 화살표나 `F3`, `Shift+F3`로 이동합니다. 터미널은 프로그램 출력만 검색하며 실행 중인 명령에 입력을 보낼 수 있습니다.
- **파일 복구** — 문서 도구는 지원되는 수정 전 파일과 32 MiB 이하의 삭제 파일을 복사합니다. 삭제한 폴더 전체나 셸에서 변경한 파일은 복구하지 못할 수 있습니다.
- **프로젝트 정보 옮기기** — 프로젝트 ID, 이름, 병합 이력은 JSON으로 내보내고 가져옵니다. 가져온 프로젝트에 로컬 폴더를 다시 연결하세요. 소스 파일, 대화, 인증 정보, 실행 중인 작업은 옮기지 않습니다.
- **기능 확장** — **도구 → 플러그인 · 스킬 · MCP**에서 플러그인을 확인하고 서버를 연결하거나 `SKILL.md`가 있는 폴더를 가져옵니다. 스킬에 포함된 스크립트를 확인하세요. `config.toml`의 stdio 명령은 Android에서 실행할 수 있어야 합니다.

## 음성, Linux와 기기 기능

### Codex Live

입력창의 Live 버튼을 눌러 Codex와 음성으로 대화하고 프로젝트 작업을 지시하거나 결과를 들을 수 있습니다. 마이크 음소거, 목소리·언어 선택, 알림에서 종료를 지원합니다. 음성 연결을 끝내도 실행 중인 작업은 계속됩니다. 작업은 말로 지시하거나 일반 대화 입력창에서 시작하세요. Live 화면의 텍스트 입력에는 음성 답변만 돌아올 수 있습니다.

기본값은 내장 엔진입니다. Linux 설치 후 Live에서 Linux Codex를 선택할 수 있고 시작에 실패해도 선택한 설정을 보존합니다. Linux Live에서 Android 음성 인식과 오프라인 재생을 선택할 수 있습니다. 음성 인식 제공자는 네트워크를 사용할 수 있습니다. [음성 입력 안내](docs/voice-input.md)를 참고하세요.

### 선택 설치하는 Linux 개발 환경

**설정 → 도구 → Linux 환경**에서 Arch Linux ARM을 설치하고 **Linux 환경 사용**을 켭니다. 약 152 MB의 루트 파일 시스템을 별도로 내려받으며 APK에는 포함하지 않습니다. 설치 전에 저장 공간을 확인하고 다운로드 무결성을 검증합니다. 설치 도중 취소하거나 실패 후 다시 시도할 수 있습니다.

활성화하면 기존 ChatGPT 계정으로 공식 OpenAI Linux ARM64 Codex CLI를 텍스트 대화에 사용할 수 있습니다. 앱은 CLI 다운로드의 SHA-512 무결성과 app-server 초기화를 검증하고, 작업이 없을 때 엔진을 전환합니다. 모델 목록을 새로고침하면 현재 선택된 엔진에서 조회합니다. Live 음성은 기본적으로 번들 Android 엔진을 사용합니다. Linux 환경을 켠 뒤 **Live에 Linux Codex 사용**을 선택하면 Live에서도 공식 Linux 모델 목록을 사용할 수 있습니다. 선택한 Linux 엔진을 시작할 수 없으면 음성 대화에 오류가 표시됩니다. Linux를 사용할 수 없는 경우 텍스트 대화는 계속 번들 엔진을 사용할 수 있습니다.

앱 터미널에서 Linux 명령을 실행할 수 있습니다. Codex는 기존 셸 도구와 승인 절차를 통해 `mc-linux -- /bin/bash -lc '명령'`을 사용할 수 있습니다. 현재 프로젝트는 Linux의 `/workspace`에 연결하고, 설치한 패키지와 Linux 홈은 앱 내부에 보관합니다. Linux 환경을 삭제해도 연결된 프로젝트 폴더는 유지됩니다. [Linux 환경 설치와 사용](docs/linux-runtime.md#설치와-사용).

### 휴대폰 제어와 플로팅 대화

**설정 → 도구 → 휴대폰 제어**에서 접근성 서비스를 연결한 뒤, 직접 제어를 켜고 **새 대화**에서 요청합니다. 다른 앱을 열고 화면을 확인하거나 탭·입력·스크롤할 수 있습니다. 화면 위 중지 버튼으로 끌 수 있으며 앱 프로세스가 재시작되면 제어가 꺼집니다.

Android 10은 화면 요소를 읽고, Android 11 이상은 스크린샷도 사용합니다. **제어에 사용되는 화면 내용과 이미지는 AI 서비스로 전송되고 대화 기록에 남을 수 있습니다.**

접근성 서비스가 연결되어 있으면 **플로팅 대화 열기**로 다른 앱 위에서도 대화할 수 있습니다. 메인 대화의 음성 입력은 별도 화면 대신 입력창 안에서 녹음 상태·인식 중인 텍스트·완료·취소를 표시합니다. 결과는 초안에 넣으며 확인한 뒤 직접 전송합니다. 플로팅 음성 입력은 기기의 별도 인식 화면을 사용합니다. 인식 엔진은 기기의 음성 서비스이며 ChatGPT 앱의 음성 엔진과 같지 않습니다. 서비스에 따라 외부 서버와 인터넷을 사용할 수 있습니다.

[휴대폰 제어 안내](docs/phone-use.md) · [플로팅 대화와 변경 사항](docs/floating-and-changes.md) · [음성 입력 안내](docs/voice-input.md)

### 이미지·지침·개발 도구

- **이미지:** 여러 결과를 갤러리로 묶어 확대·넘기기·개별 원본 저장을 제공합니다. 생성 기능의 사용 가능 여부는 엔진과 계정에 따릅니다.
- **맞춤 지침:** 설정에서 언어·말투·작업 규칙을 편집합니다. 실제 Codex 전역 지침 파일에 저장하고 다음 요청부터 다시 읽습니다.
- **대화 아이콘:** 지피티·클로드·제미나이별 CodePet 이모티콘 25종을 기본으로 사용합니다. 설정 → 일반에서 대화 아이콘을 켜거나 끕니다. 생성 이미지와 첨부 사진에는 영향을 주지 않습니다.
- **로컬 캐릭터 팩:** **설정 → 일반**에서 `character-packs` 루트 폴더를 한 번 선택합니다. `Documents/MobileCodex/character-packs`는 예시일 뿐 어느 일반 폴더든 연결할 수 있습니다. 루트 아래 팩 폴더에 32개 이미지를 복사하고 `mapping.json`을 둔 뒤 새로고침하고 목록에서 팩을 선택하세요. 파일을 바꾸거나 삭제한 뒤에도 새로고침하며, 접근 권한을 잃으면 루트 폴더를 다시 선택하세요. 각 팩은 `mapping.json`으로 32개 기본 상태 키를 연결하며 PNG·WebP는 파일당 4 MiB 이하, 가로·세로 각각 2048px 이하이어야 합니다. [32개 상태 전체 예제](docs/examples/character-pack-default/README.md)를 참고하세요.
- **도구 진단:** 설정 → 도구 → **도구 실행 확인**에서 Python·Node.js·Git 등의 실행 상태를 로그인 없이 확인합니다.

## Android에서 알아둘 점

기기별 동작은 Android·WebView·권한 설정에 따라 달라질 수 있습니다. 자동 테스트와 실기기 확인 범위는 [검증 기록](docs/verification.md)과 [기기 검증 목록](docs/device-validation.md)을 참고하세요.

- **파일 접근:** Android가 허용한 범위에서 동작합니다. 다른 앱의 비공개 데이터나 시스템 보호 영역에는 접근할 수 없으며, 전체 파일 접근은 루트 권한이 아닙니다. 클라우드 문서 제공자 폴더는 일반 셸 경로 대신 문서 도구를 사용합니다.
- **승인 방식:** 대화 입력창의 모델 옆에서 **승인 받기 / 자동 검토 / 모두 허용**을 선택합니다. 자동 검토는 승인 요청을 Codex 위험 검토기에 맡기며 파일 접근 범위와는 별도입니다.
- **작업 권한:** Android 포트에는 데스크톱의 명령 샌드박스가 없으며, 셸의 OS 접근 경계는 Android 앱 권한입니다.
- **명령 호환성:** Python·JavaScript와 Android 호환 패키지를 대상으로 합니다. 컴파일러·JDK·Perl·SSH 클라이언트는 번들하지 않습니다. 일반 Linux/Windows 실행 파일과 네이티브 확장이 모두 호환되지는 않습니다.
- **저장 위치:** 공유 저장소는 실행·심볼릭 링크를 제한할 수 있어 npm 설치·Git 작업에는 앱 내부 경로가 적합합니다. 일반 대화의 터미널은 앱 내부 작업 폴더를 사용합니다.
- **편집과 복구:** 내장 텍스트 편집기는 UTF-8 1 MiB까지 지원합니다. 문서 도구는 수정 전 파일과 32 MiB 이하의 삭제 파일을 복사하지만, 셸 변경이나 디렉터리 전체 삭제까지 복구하지는 않습니다. 일반 Codex 도구·셸에는 편집기 크기 한도를 적용하지 않습니다.
- **터미널:** 실행 중인 프로그램에 입력을 보내고 출력을 읽을 수 있습니다. 전체 화면 터미널 에뮬레이터는 아니며, Git 커밋과 예약 자동화 전용 화면은 제공하지 않습니다.
- **백그라운드:** foreground service로 작업을 유지하지만 제조사 배터리 관리에 따라 중단될 수 있습니다.

## 릴리즈와 검사

[Android 워크플로](https://github.com/nokryong/mobile-codex/actions/workflows/android.yml)는 `main`의 검사, 빌드와 기존 서명 인증서 검증에 성공하면 새 버전을 공개합니다. 알파 빌드는 시험판으로 표시하며, 게시한 파일은 덮어쓰지 않습니다. 다음 버전은 `versionName`과 `versionCode`를 함께 올리고 [docs/releases](docs/releases/)에 한·영 노트를 추가하세요. 이 파일은 APK와 GitHub 릴리즈에 함께 들어갑니다.

설치 파일은 공개 [릴리즈 페이지](https://github.com/nokryong/mobile-codex/releases)에서 받습니다. Actions의 `ui-check-reports`와 `android-check-reports`에는 진단 자료를 7일간 보관합니다. `mobile-codex-test-apk`는 `apk_only`를 선택한 수동 검사에서만 생성하며, Actions 산출물을 받으려면 GitHub 로그인이 필요합니다.

지난 버전에서는 [업데이트 미리 받기](docs/releases/0.5.2.md), [Linux Live 음성과 대화 복구](docs/releases/0.5.1.md), [Live 캐릭터 표시](docs/releases/0.4.9.md), [Linux Live와 번역](docs/releases/0.4.8.md), [Python과 Linux 환경 준비](docs/releases/0.4.7.md)를 개선했습니다. 기여해 주신 [WikiSteve](https://github.com/WikiSteve)님과 [nightshadecf](https://github.com/nightshadecf)님께 감사드립니다.

<details>
<summary>이전 버전의 대화, Git, 스킬과 이미지 화면</summary>

<p>
  <img width="24%" alt="General chat" src="https://github.com/user-attachments/assets/14dd8782-58eb-4784-96bc-aaa190adfa87" />
  <img width="24%" alt="Git clone" src="https://github.com/user-attachments/assets/84b311d7-c584-4107-a09e-07862b11797d" />
  <img width="24%" alt="Skill selection" src="https://github.com/user-attachments/assets/e2ca66de-9ac6-4044-89c5-4daf41c8e308" />
  <img width="24%" alt="Image generation" src="https://github.com/user-attachments/assets/7beb3213-9051-4fc8-9051-40ff5fc45a5a" />
</p>

</details>

## 직접 빌드하기

Linux 또는 WSL의 Linux 파일 시스템에서 빌드하면 경로와 심볼릭 링크를 사용하는 테스트까지 실행할 수 있습니다. JDK 17, Android SDK Platform 35, Build Tools 35.0.0, NDK 28.2.13676358, Python 3, Node.js 22.23.4(저장소의 .nvmrc 기준)가 필요합니다. `ANDROID_HOME`은 Android SDK 경로로 설정합니다.

```sh
python3 tools/prepare_runtime.py
python3 -m pip install -r tools/requirements-devtools.txt
python3 tools/build_native.py --ndk "$ANDROID_HOME/ndk/28.2.13676358"
python3 tools/prepare_devtools.py
npm ci --ignore-scripts
npm test
npm run test:project-transfer
npx playwright install --with-deps chromium
npm run test:layout
python3 -m unittest discover -s tests -p 'test_*.py'
./gradlew assembleDebug testDebugUnitTest lintDebug assembleDebugAndroidTest
```

APK 경로: `app/build/outputs/apk/debug/app-debug.apk`

<details>
<summary>서명과 실기기 테스트</summary>

프로젝트 전용 서명을 사용하려면 빌드 프로세스에 다음 환경 변수를 제공합니다. 값이 없으면 Android 기본 debug 서명을 사용합니다.

| 환경 변수 | 값 |
| --- | --- |
| `MOBILE_CODEX_KEYSTORE` | 키스토어의 절대 경로 |
| `MOBILE_CODEX_KEY_ALIAS` | 키 별칭 |
| `MOBILE_CODEX_STORE_PASSWORD` | 키스토어 비밀번호 |
| `MOBILE_CODEX_KEY_PASSWORD` | 키 비밀번호 |

키와 비밀번호는 저장소 밖에 보관하고, 업데이트를 배포할 때 같은 서명키를 유지합니다.

ARM64 기기를 연결한 경우:

```sh
./gradlew connectedDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

런타임 테스트는 별도 테스트 홈에서 실행하며 사용자의 로그인 파일을 사용하지 않습니다. 일반 x86 Linux CI에서 Android ARM64 프로세스의 실기기 실행까지 확인하는 것은 아닙니다.

</details>

## 문서와 출처

| 문서 | 내용 |
| --- | --- |
| [입력과 첨부](docs/input-protocol.md) | 파일·앱 멘션, 스킬, 첨부 전달과 저장 방식 |
| [기기 내 개발 도구](docs/android-devtools.md) | Python·Node.js·Git 패키징, 출처와 제약 |
| [Git 런타임 수정](docs/git-runtime-fix.md) | 공유 라이브러리 로딩 문제의 원인과 검증 |
| [업데이트와 배포](docs/app-updates.md) | APK 검증, 서명 호환성, 릴리스 준비 |
| [검증 기록](docs/verification.md) | 테스트 결과와 실기기 미확인 항목 |
| [서드파티 고지](THIRD_PARTY_NOTICES.md) | 포함된 구성 요소의 출처와 라이선스 |

Android 실행 엔진은 [DioNanos/codex-termux](https://github.com/DioNanos/codex-termux/tree/v0.162.1-termux.1)의 `@mmmbuto/codex-cli-termux@0.162.1-termux.1`에 [Live 음성 패치](tools/runtime-patches/README.md)를 적용한 버전입니다. UI와 엔진은 [Codex app-server](https://github.com/openai/codex/tree/main/codex-rs/app-server)의 JSON-RPC 프로토콜로 연결합니다. Termux 앱을 설치하는 방식이 아니라 Android 네이티브 실행 파일을 APK에 포함해 직접 실행합니다.

앱 내부 Linux를 켜면 일반 대화용 Codex는 OpenAI의 공식 Linux ARM64 CLI를 자동으로 확인합니다. 다운로드 무결성과 app-server 연결을 검증한 뒤 유휴 상태에서 새 버전을 적용합니다. 기존 GPT 계정을 그대로 사용합니다. Live 음성은 설정에서 Linux Codex를 선택할 수 있으며, 기본값은 APK에 포함된 엔진입니다.

엔진·개발 도구의 버전과 체크섬은 [`runtime-lock.json`](tools/runtime-lock.json)과 [`devtools-lock.json`](tools/devtools-lock.json)에 고정합니다. Android 패키징에 필요한 실행 파일 이름과 라이브러리 참조를 조정하며, 준비 스크립트와 변경 사항을 저장소에 포함합니다. 원본 LICENSE·NOTICE는 APK에, 개발 도구의 대응 소스는 빌드 산출물에 포함합니다. 재배포 시에도 해당 고지와 소스를 함께 제공하세요.

인증 정보는 앱 비공개 저장소에 보관하며 Android 백업·기기 전송에서 제외합니다. 저장소에는 앱 소스·에셋·테스트·빌드 설정을 관리하고, 개인 설정·로그·서명키·인증 파일·빌드 산출물은 커밋하지 않습니다.

## 라이선스와 기여

Mobile Codex의 자체 작성 코드와 독자적으로 제작한 아트워크는 **[GPL-3.0-only](LICENSE)**로 제공합니다. Copyright © 2026 nokryong and contributors. 서드파티 구성 요소에는 각각의 라이선스가 유지되며, 이 라이선스가 제삼자의 상표 사용 권리를 부여하지는 않습니다. [서드파티 고지](THIRD_PARTY_NOTICES.md)를 함께 확인하세요.

버그 제보, 코드 개선과 번역 기여를 환영합니다. 자체 코드에 대한 기여는 GPL-3.0-only로 제공됩니다. 제보에는 기기·Android·앱 버전과 재현 방법을 포함하고 인증 정보와 개인 내용을 제거해 주세요. 번역 방법은 [Localization](docs/localization.md)에 정리했습니다.
