<div align="center">

# 자원도감 Backend

소재 정보와 사진을 받아 AI 놀이 장면 생성을 맡기고, 결과를 저장하는 **자원도감**의 API 서버입니다.

![Java](https://img.shields.io/badge/Java_21-437291?style=flat-square&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot_3.4-6DB33F?style=flat-square&logo=springboot&logoColor=white)
![MySQL](https://img.shields.io/badge/MySQL_8.0-4479A1?style=flat-square&logo=mysql&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-2496ED?style=flat-square&logo=docker&logoColor=white)
![AWS](https://img.shields.io/badge/AWS_EC2_·_S3-232F3E?style=flat-square)

[서비스](https://kakaozaone.site) · [프로젝트 소개](https://github.com/kakaoZAONE) · [Frontend](https://github.com/kakaoZAONE/FE) · [AI](https://github.com/chaeyeoniklmw/kakao_ai)

</div>

<br />

## 놀이 장면이 만들어지는 과정

```mermaid
sequenceDiagram
    participant FE as Frontend
    participant BE as Backend
    participant S3 as S3
    participant AI as AI 서버
    FE->>BE: 업로드 주소 요청
    BE-->>FE: Presigned URL
    FE->>S3: 소재 사진 업로드
    FE->>BE: 소재 등록, 탐색 생성 요청
    BE-->>FE: 탐색 ID (생성 중)
    BE->>AI: 소재 정보와 사진 전달
    loop 끝날 때까지
        FE->>BE: 상태 조회
    end
    AI-->>BE: 탐색 · 변형 · 조합 장면
    BE->>S3: 장면 이미지 저장
    BE-->>FE: 완성된 결과
```

<br />

## 설계할 때 정한 것

- **생성은 뒤에서 처리**: AI 작업은 별도 스레드 풀에서 돌리고 요청에는 바로 응답합니다.
- **일부만 실패해도 결과는 살리기**: 세 장면 중 일부만 성공하면 `PARTIAL_SUCCESS`로 남기고, 실패한 장면만 다시 만들 수 있습니다. 다시 만들기가 실패해도 기존 장면은 그대로입니다.
- **AI 중복 호출 막기**: `Idempotency-Key`가 같은 요청은 한 번만 처리하고, 사용자마다 시간당 생성 횟수를 제한합니다.
- **AI를 끌 수 있게**: `AI_ENABLED=false`면 생성 요청에만 안내 메시지(503)를 돌려주고 나머지 기능은 그대로 동작합니다.
- **외부 AI 동의 확인**: 동의하지 않은 요청은 AI로 보내지 않습니다.
- **로그인은 저장할 때만**: 비회원도 게스트 세션으로 결과까지 볼 수 있습니다.

<br />

## API

기본 경로는 `/api/v1`입니다. 로컬에서 서버를 띄우면 [Swagger UI](http://localhost:8080/swagger-ui.html)에서 요청·응답 형식을 볼 수 있습니다.

| 구분 | Method | Path | 설명 |
| --- | --- | --- | --- |
| 샘플 | `GET` | `/samples` | 샘플 목록 |
| | `GET` | `/samples/{sampleId}` | 샘플 상세 |
| 세션 | `POST` | `/guest-sessions` | 비회원 세션 발급 |
| 업로드 | `POST` | `/uploads` | 업로드 주소 발급 |
| | `POST` | `/uploads/{assetId}/complete` | 업로드 완료 처리 |
| 소재 | `GET` | `/material-categories` | 재질·형태 등 선택 항목 |
| | `POST` | `/materials` | 소재 등록 |
| | `GET` · `PATCH` | `/materials/{materialId}` | 소재 조회 · 수정 |
| 탐색 | `POST` | `/materials/{materialId}/explorations` | 놀이 장면 3개 생성 |
| | `GET` | `/explorations/{explorationId}` | 결과·진행 상태 조회 |
| | `POST` | `/explorations/{explorationId}/scenes/{sceneType}/regenerate` | 장면 하나 다시 만들기 |
| | `POST` | `/explorations/{explorationId}/save` | 결과 저장 |
| 계정 | `POST` | `/auth/signup` · `/auth/login` · `/auth/logout` | 가입 · 로그인 · 로그아웃 |
| | `GET` | `/auth/me` | 내 정보 |
| 내 기록 | `GET` | `/me/materials` | 저장한 소재 목록 |
| | `GET` | `/me/materials/{materialId}/explorations` | 소재별 탐색 기록 |
| | `DELETE` | `/me/materials/{materialId}` · `/me/explorations/{explorationId}` | 소재 · 탐색 삭제 |
| | `POST` | `/me/explorations/bulk-delete` | 탐색 일괄 삭제 |

`sceneType`은 `EXPLORE`(탐색), `TRANSFORM`(변형), `COMBINE`(조합)입니다.

<br />

## 실행하기

JDK 21과 Docker가 필요합니다.

```bash
git clone https://github.com/kakaoZAONE/loopers-commerce.git
cd loopers-commerce

# MySQL 실행
docker compose -f docker/infra-compose.yml up -d

# 서버 실행 (http://localhost:8080)
./gradlew :apps:commerce-api:bootRun
```

로컬에서는 사진을 S3 대신 `./storage` 폴더에 저장합니다. 서버를 다시 켜면 DB 테이블도 새로 만들어지니 주의하세요.

놀이 장면을 실제로 만들려면 [kakao_ai](https://github.com/chaeyeoniklmw/kakao_ai) 서버를 8000번 포트에 함께 띄워야 합니다.

**테스트** (Testcontainers를 쓰므로 Docker가 켜져 있어야 합니다)

```bash
./gradlew test
```

<details>
<summary><b>주요 환경 변수</b></summary>

<br />

| 이름 | 설명 | 기본값 |
| --- | --- | --- |
| `AI_BASE_URL` | AI 서버 주소 | `http://localhost:8000` |
| `AI_ENABLED` | AI 생성 켜기·끄기 | `true` |
| `AI_RATE_LIMIT_PER_HOUR` | 사용자별 시간당 생성 횟수 | `20` |
| `STORAGE_TYPE` | 사진 저장 위치 (`s3` · `local`) | 로컬 `local`, 그 외 `s3` |
| `S3_BUCKET` · `S3_REGION` | S3 버킷 · 리전 | 없음 · `ap-northeast-2` |
| `CORS_ALLOWED_ORIGINS` | 허용할 프론트 주소 | 프로필별 설정 |
| `GUEST_SECRET` | 비회원 세션 서명 키 | 배포 시 필수 변경 |

</details>

<br />

## 폴더 구조

Loopers Spring 템플릿을 바탕으로 만든 멀티 모듈 프로젝트입니다.

```text
├── apps/commerce-api   자원도감 API
│   ├── interfaces      컨트롤러, 요청·응답 형식
│   ├── application     기능별 흐름
│   ├── domain          소재, 탐색, 업로드, 사용자
│   ├── infrastructure  JPA, S3, AI 서버 연동
│   └── support         인증, 에러, 호출 제한, 설정
├── modules/jpa         DB 설정
├── supports            JSON, 로깅, 모니터링
├── ai-server           초기 AI 서버 (지금은 kakao_ai 사용)
├── docker              로컬·배포용 Compose
└── http                API 요청 예시
```

<br />

## 배포

`main`에 반영되면 GitHub Actions가 Docker 이미지를 만들어 GHCR에 올립니다. EC2는 약 5분마다 새 이미지를 확인해 백엔드를 다시 띄우고, 응답이 정상인지 확인합니다. 실패하면 이전 이미지로 되돌립니다.

<br />

## 만든 사람

**Backend** 박지현 · 지현아 · 남예은

서울여자대학교 RE:PLAY · 카카오 테크포임팩트 캠퍼스 2026-2
