# tipping-fake-pg (FakePay)

티핑 시연용 **가짜 결제대행사**. 실제 결제는 일어나지 않는다. 티핑 서버와는 `tipping/docs/pg-contract.md` 계약으로만 만난다.

- Spring Boot 3.5 / Java 25 / Gradle, 저장소는 H2 파일 DB(MySQL 불필요)
- P-01 결제창(Thymeleaf), P-02 장애 주입 패널 + JSON API, 보류·확정·해제·조회 API, 요청 원장

## 실행

### 로컬

```bash
./gradlew bootRun            # http://localhost:8090  (장애 주입 패널: /admin/faults)
./gradlew test
```

### Docker

```bash
docker build -t tipping-fake-pg .
docker run -d --name fakepay -p 8090:8090 -v fakepay-data:/data \
  -e PG_SHARED_SECRET=<티핑과 같은 값> \
  -e TIPPING_CALLBACK_URL=http://<티핑 서버 내부 주소>:8080/api/pg/callback \
  tipping-fake-pg
```

원장은 `/data/fakepay`(H2 파일)에 남으므로 볼륨을 붙이면 재시작해도 멱등 기록이 유지된다.

## 환경변수

| 이름 | 기본값 | 뜻 |
| --- | --- | --- |
| `PORT` | `8090` | 서버 포트 (계약의 로컬 예시 `PG_INTERNAL_URL=http://localhost:8090`과 맞춤) |
| `PG_SHARED_SECRET` | `local-pg-shared-secret-change-me` | HMAC-SHA256 공유 비밀값. 티핑과 같아야 한다. 저장소에는 placeholder만 둔다 |
| `TIPPING_CALLBACK_URL` | `http://localhost:8080/api/pg/callback` | 콜백을 보내는 티핑 주소이자, 결제창 주소의 `callbackUrl` 허용 값 |
| `PG_DB_PATH` | `./data/fakepay` | H2 파일 DB 경로(확장자 제외) |
| `PG_HANG_SECONDS` | `30` | "응답 없음" 주입 시 연결을 붙잡아 두는 시간(초). 이후 응답 없이 닫는다(503, 본문 없음) |

## 엔드포인트

### 결제창 (브라우저)

| 메서드 | 경로 | 설명 |
| --- | --- | --- |
| GET | `/pay?participationId&amount&idempotencyKey&methodCode&returnUrl&callbackUrl&expiresAt&sig` | P-01. 서명·만료·콜백 주소 검증 후 카드 입력 화면. 같은 키 결과가 있으면 새 보류 없이 바로 `returnUrl`로 302 |
| POST | `/pay` | 카드 입력 제출 → 보류 기록 → 서명된 서버 간 콜백 → `returnUrl&result=SUCCESS\|FAIL\|PENDING&idempotencyKey=…` 302 |

지원 수단(`methodCode`): `CARD`(카드), `EASY`(간편결제: 휴대폰 번호 + 간편 비밀번호 6자리). 그 밖의 코드는 400 안내 화면(서버 간 `/pg/holds`도 400).
확정·해제·조회는 `holdIdempotencyKey` 기준이라 수단과 무관하다.

시험용 카드: 아무 번호나 성공. `0000`으로 끝나거나 `4000 0000 0000 0002`면 `CARD_DECLINED`, `1111`로 끝나면 `INSUFFICIENT_FUNDS`.

EASY에도 카드와 같은 거절 규칙을 쓴다. 입력한 휴대폰 번호가 `0000`으로 끝나면 `CARD_DECLINED`, `1111`로 끝나면 `INSUFFICIENT_FUNDS`이고, 그 밖에는 성공이다(계약 7.3에 EASY 전용 failCode가 없어 기존 코드를 그대로 쓴다). 간편 비밀번호는 형식(숫자 6자리)만 보고 저장하지 않는다.

### 서버 간 API (헤더 `X-Signature` 필수, 본문 바이트 그대로 HMAC-SHA256 hex)

| 메서드 | 경로 | 설명 |
| --- | --- | --- |
| POST | `/pg/holds` | 보류(결제창과 같은 원장·같은 멱등 규칙. 부하·계약 시험용) |
| POST | `/pg/captures` | 확정 |
| POST | `/pg/releases` | 해제 |
| POST | `/pg/inquire` | 어떤 키든 조회 (모르는 키는 `200 UNKNOWN/NONE`) |
| GET | `/pg/health` | 서명 불필요. 보류 장애(응답 없음, 실패율 100%, 지연 2초 이상)가 켜지면 `503` |

### 관리·측정 API (서명 없음. 공개 주소에 열어 둘 때는 보안 그룹으로 막는다)

| 메서드 | 경로 | 설명 |
| --- | --- | --- |
| GET | `/pg/admin/ledger?participationId=&idempotencyKey=&type=&afterId=&limit=` | 요청 원장(id 오름차순). 키·지연·주입 여부·소요 시간 포함 |
| GET | `/pg/admin/ledger/summary` | 요청 수, 상태별 보류 수, `holdKeysWithMultipleSuccess`, `participationsWithMultipleActiveHolds`, `doubleHoldViolations`(0이어야 "이중 결제 0") |
| GET | `/pg/admin/holds?participationId=` | 보류 현재 상태(A-06 대조용) |
| POST | `/pg/admin/reset` | 원장·멱등 기록·보류 전부 삭제(측정 사이 초기화). 장애 설정은 그대로 |
| GET | `/pg/admin/faults` | 장애 주입 현재 상태 |
| PUT | `/pg/admin/faults/{HOLD\|CAPTURE\|RELEASE\|INQUIRE}` | 본문 `{"delaySeconds":3,"failureRatePercent":30,"noResponse":false,"dropBeforeProcessing":false}` (빠진 값은 0/false) |
| POST | `/pg/admin/faults/preset/{normal\|slow\|drop\|fail30}?types=HOLD,CAPTURE` | 프리셋 적용. `types` 생략 시 4종 모두 |
| POST | `/pg/admin/faults/reset` | 모두 정상으로 |

### 화면

| 경로 | 설명 |
| --- | --- |
| `/admin/faults` | P-02 장애 주입 패널(상태 배지, 프리셋, 요청 종류별 설정) |

## 동작 메모

- **멱등**: 같은 키 + 같은 내용은 저장된 첫 결과를 `replayed:true`로 돌려준다. 같은 키 + 다른 내용은 `409 IDEMPOTENCY_CONFLICT`. 같은 보류를 건드리는 요청은 키별 락으로 한 줄로 처리한다.
- **장애 주입**: 지연·응답 없음은 처리(원장 기록)를 한 뒤 적용한다. `dropBeforeProcessing`을 켜면 응답 없음에서 처리도 하지 않는다. 요청 실패는 처리하지 않고 `FAIL INJECTED_FAILURE`를 준다. 설정은 메모리에만 있어 재시작하면 정상으로 돌아온다.
- **콜백**: 결제창이 보류 결과를 기록한 직후 서명해 보내고(3초 제한), 200이 아니면 1·2·4·8·16초 뒤 최대 5회 재전송(같은 본문·같은 서명). 재전송 일정은 메모리에만 있다. 콜백은 장애 주입 대상이 아니다.
- 시각은 KST.

## CI/CD

GitHub Actions 워크플로: `.github/workflows/ci-cd.yml`

- **언제**: `main`·`dev`에 push, `main`을 향한 PR, 수동 실행(`workflow_dispatch`). 같은 브랜치의 이전 실행은 새 실행이 시작되면 취소된다.
- **test**: Java 25(Temurin)로 `./gradlew test`. 테스트는 H2 메모리 DB만 쓰므로 외부 서비스가 필요 없다. 실패하면 `build/reports/tests`를 artifact로 올린다.
- **image**: `main`에서 test가 통과하면 Dockerfile을 빌드해 GHCR에 올린다.
  - 주소: `ghcr.io/<소유자(소문자)>/tipping-fake-pg`
  - 태그: `latest`, 짧은 커밋 해시(예: `sha-1a2b3c4`)
- GHCR 패키지는 처음 올라가면 비공개다. 서버에서 로그인 없이 받으려면 GitHub의 패키지 설정에서 공개로 바꾸거나, 서버에서 `docker login ghcr.io`를 한다.
- 서버 배포(SSH 등)는 클라우드가 정해진 뒤 추가한다.
