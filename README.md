<div align="center">

<img src="docs/deploy-readme-assets/deploy-banner.png" alt="AI-Powered Local Services Marketplace — Deployment & operations handbook" width="100%">


<img src="docs/deploy-readme-assets/Logo.png" alt="Marketplace project logo" width="250">

# 🛠️ AI-Powered Local Services Marketplace

### Deployment & operations handbook

**Gamage Recruiters (PVT) Ltd. · Software Engineering Team 409**

**Team Lead Intern – Software Engineering:** Sithum Buddhika Jayalal

<img alt="Branch: deploy" src="https://img.shields.io/badge/Branch-deploy-B45309?style=flat-square">
<img alt="Stage: Deployment preparation" src="https://img.shields.io/badge/Stage-Deployment%20preparation-A16207?style=flat-square">
<img alt="Hosting: In progress" src="https://img.shields.io/badge/Hosting-In%20progress-A16207?style=flat-square">
<img alt="Team: 409" src="https://img.shields.io/badge/Team-409-0369A1?style=flat-square">

<img alt="Frontend: React 19" src="https://img.shields.io/badge/Frontend-React%2019-087EA4?style=flat-square&logo=react&logoColor=white">
<img alt="Build: Vite 8" src="https://img.shields.io/badge/Build-Vite%208-646CFF?style=flat-square&logo=vite&logoColor=white">
<img alt="Backend: Spring Boot 3.5" src="https://img.shields.io/badge/Backend-Spring%20Boot%203.5-6DB33F?style=flat-square&logo=springboot&logoColor=white">
<img alt="Runtime: Java 17" src="https://img.shields.io/badge/Runtime-Java%2017-E76F00?style=flat-square&logo=openjdk&logoColor=white">
<img alt="Database: MongoDB" src="https://img.shields.io/badge/Database-MongoDB-47A248?style=flat-square&logo=mongodb&logoColor=white">
<img alt="REST: /api/v1" src="https://img.shields.io/badge/REST-%2Fapi%2Fv1-EA580C?style=flat-square">
<img alt="Realtime: STOMP" src="https://img.shields.io/badge/Realtime-STOMP-4F46E5?style=flat-square">
<img alt="Payments: Stripe Test Mode" src="https://img.shields.io/badge/Payments-Stripe%20Test%20Mode-635BFF?style=flat-square&logo=stripe&logoColor=white">
<img alt="Media: Cloudinary" src="https://img.shields.io/badge/Media-Cloudinary-3448C5?style=flat-square&logo=cloudinary&logoColor=white">
<img alt="Email: Brevo" src="https://img.shields.io/badge/Email-Brevo-0B996E?style=flat-square">
<img alt="AI: Gemini + optional CNN" src="https://img.shields.io/badge/AI-Gemini%20%2B%20optional%20CNN-7C3AED?style=flat-square">
<img alt="Hosting target: Vercel + Render" src="https://img.shields.io/badge/Hosting%20target-Vercel%20%2B%20Render-111827?style=flat-square">

[🏠 Repository](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace) · [🌿 Develop](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/develop) · [🧪 Testing](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/Testing) · [☁️ Deploy](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/deploy) · [🔀 Pull Requests](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/pulls)

</div>

---

> **Documentation baseline — 22 December 2026.** This branch is the independent Phase 06 deployment and operations baseline for FYXO. Repository-level frontend and backend hosting preparation has been reviewed; the backend runtime PR #128 has been merged. Hosted services, environment injection and end-to-end verification are still pending. No live deployment or production release clearance is claimed.

<a name="contents"></a>

## 📌 Table of Contents

| | |
| --- | --- |
| 01. [🎯 Branch purpose](#branch-purpose) | 08. [🔗 External integrations](#external-integrations) |
| 02. [🌐 Deployment status and URLs](#deployment-status) | 09. [🧪 Hosted verification](#hosted-verification) |
| 03. [🏗️ Hosting architecture](#hosting-architecture) | 10. [🔐 Security and release boundaries](#security-boundaries) |
| 04. [📦 Repository preparation](#repository-preparation) | 11. [🩺 Operations and rollback](#operations) |
| 05. [🗄️ MongoDB Atlas](#database) | 12. [🌿 GitHub workflow](#github-workflow) |
| 06. [☁️ Backend — Render](#render) | 13. [👥 Deployment responsibilities](#responsibilities) |
| 07. [▲ Frontend — Vercel](#vercel) | 14. [🏁 Handover and references](#handover) |

---

<a name="branch-purpose"></a>

## 🎯 Branch purpose

FYXO is an AI-powered local services marketplace designed to connect customers, verified service providers and platform administrators through discovery, bookings, communication, payments, reviews and dispute resolution.

The `deploy` branch contains the hosting-specific configuration and operational documentation needed to run the marketplace outside the local development and QA environments. Its first target is an isolated, controlled demonstration/staging environment with synthetic data and Stripe Test Mode.

| Permanent branch | Role |
| --- | --- |
| [`main`](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/main) | Default branch; stable project showcase and handover baseline |
| [`develop`](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/develop) | Engineering handbook and development integration |
| [`Testing`](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/Testing) | QA evidence, security assessment and regression reference |
| [`deploy`](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/deploy) | Independent deployment integration and hosted application source |

**Branch policy:** all four long-lived branches are retained separately. Both hosting platforms must use `deploy` as the intended deployment source. Do not merge `deploy` into `main`.

---

<a name="deployment-status"></a>

## 🌐 Deployment status and URLs

<!-- UPDATE AFTER HOSTED VERIFICATION: keep this section as the single canonical endpoint/status register. -->

| Deployment record | Current value |
| --- | --- |
| SDLC phase | Phase 06 — Deployment |
| Environment | Isolated demonstration / staging (planned) |
| Frontend hosting | Vercel — pending configuration and verification |
| Backend hosting | Render — pending configuration and verification |
| Database | MongoDB Atlas — pending isolated staging setup |
| Frontend application URL | Pending |
| Backend service URL | Pending |
| REST API base URL | Pending (backend origin + `/api/v1`) |
| Backend health URL | Pending (backend origin + `/api/health`) |
| WebSocket endpoint | Pending (backend origin using WSS + `/ws`) |
| Deployed frontend revision | Pending |
| Deployed backend revision | Pending |
| Hosted integration verification | Not yet completed |
| Release clearance | Pending |

> [!IMPORTANT]
> A deployed service URL, successful build or responding health endpoint alone does not establish full application readiness. Publish confirmed URLs and update verification status only after the relevant hosted checks have been performed.

---

<a name="hosting-architecture"></a>

## 🏗️ Hosting architecture

```mermaid
flowchart LR
  U[Customer / Provider / Admin] -->|HTTPS| V[Vercel - React SPA]
  U -->|HTTPS REST /api/v1| R[Render - Spring Boot]
  U -->|WSS /ws| R
  R -->|TLS| M[(MongoDB Atlas)]
  R --> C[Cloudinary]
  R --> B[Brevo]
  R --> G[Google identity / Gemini]
  R --> S[Stripe Test Mode]
  S -->|Signed webhook| R
  R -. Optional private integration .-> A[AI-004 inference service]
```

The frontend is a React/Vite SPA. The backend is a Java 17/Spring Boot modular monolith packaged as a Docker image. MongoDB supports application persistence and transaction-sensitive workflows. Integrations must use approved staging credentials, restricted access and explicit feature configuration.

---

<a name="repository-preparation"></a>

## 📦 Repository preparation

| Work item | Evidence / status |
| --- | --- |
| Frontend hosting configuration | [PR #123](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/pull/123) — Vercel SPA fallback, Node runtime, environment template and fixture guard reviewed; confirm inclusion at deployment HEAD |
| Backend runtime configuration | [PR #128](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/pull/128) — merged into `deploy` following F1/F2 corrections |
| Dynamic port binding | `server.port=${PORT:8080}` |
| Backend image packaging | `backend/Dockerfile`, Java 17 multistage build, non-root runtime |
| Build context exclusions | `backend/.dockerignore`, excludes local env files and other generated artifacts |
| Environment templates | `backend/.env.example` and `frontend/.env.example`; placeholder values only |
| Hosted verification | Pending against exact deployed revisions |

```text
backend/
  .env.example
  .dockerignore
  Dockerfile
  pom.xml
  src/main/resources/application.properties
frontend/
  .env.example
  .nvmrc
  package.json
  package-lock.json
  vercel.json
  src/
services/
  ai-moderation-service/
docs/
README.md
```

The reviewed backend package task used skipped tests for JAR packaging, not a QA waiver. Frontend PR evidence reports successful build, lint and tests for its reviewed revision. Run the relevant final checks against the actual combined deployment candidate.

---

<a name="database"></a>

## 🗄️ MongoDB Atlas — isolated staging

1. Prepare an approved Atlas deployment that supports the transactions required by the application.
2. Use a dedicated staging database and application database user with only the permissions required.
3. Restrict network access to approved service egress or private connectivity; confirm the actual hosting network requirements.
4. Store the connection string as `MONGODB_URI` in Render's server-side environment configuration.
5. Verify connectivity, indexes, transaction-sensitive operations and correct database selection after startup.

Do not connect the hosted demonstration to the team's original QA database or a real customer database. Do not publish MongoDB connection strings, credentials or internal network information.

---

<a name="render"></a>

## ☁️ Backend deployment — Render

### Intended service settings

| Setting | Value |
| --- | --- |
| Service type | Web Service |
| Linked branch | `deploy` |
| Runtime | Docker |
| Root directory | `backend` |
| Dockerfile path | `./Dockerfile` relative to root |
| Java runtime | 17 |
| Health check path | `/api/health` |
| Port | Runtime-assigned `PORT`; local fallback 8080 |
| Automatic deployments | Confirm desired policy with Team Lead; use approved revisions only |

Render builds the application from the repository Dockerfile. Configure the dashboard before starting a hosted deployment. Confirm that the container binds to the service port and is reachable through HTTPS. The health route is a startup/liveness check; validate MongoDB and external integrations separately.

### Server-side environment configuration

Use the current `backend/.env.example` and `application.properties` as the authoritative key references. Enter real values only in the approved hosting environment.

| Group | Environment variables | Intended configuration |
| --- | --- | --- |
| Runtime | `SPRING_PROFILES_ACTIVE`, `PORT` | Reviewed staging profile; platform port |
| Database | `MONGODB_URI` | Isolated Atlas connection |
| Token security | `JWT_SECRET` | Strong independently generated secret |
| Origins | `CORS_ALLOWED_ORIGINS`, `WEBSOCKET_ALLOWED_ORIGIN`, `FRONTEND_BASE_URL` | Exact approved Vercel HTTPS origin |
| Authentication | `REQUIRE_EMAIL_VERIFICATION`, `AUTH_EMAIL_VERIFICATION_EXPIRY_MINUTES`, `AUTH_PASSWORD_RESET_EXPIRY_MINUTES` | Verification enabled; approved expiry settings |
| Email | `EMAIL_PROVIDER`, `BREVO_API_KEY`, `EMAIL_FROM_ADDRESS`, `EMAIL_FROM_NAME` | Approved Brevo sender and credentials |
| Media | `CLOUDINARY_CLOUD_NAME`, `CLOUDINARY_API_KEY`, `CLOUDINARY_API_SECRET` | Restricted approved staging account |
| Google | `GOOGLE_CLIENT_ID` | Matching public client ID, if enabled |
| Stripe | `STRIPE_ENABLED`, `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET` | Approved Test Mode only; signed webhook |
| Stripe redirects | `STRIPE_CHECKOUT_SUCCESS_URL`, `STRIPE_CHECKOUT_CANCEL_URL` | Exact approved frontend payment result route |
| Financial jobs | `PAYMENT_EARNINGS_RECOGNITION_ENABLED`, `PAYMENT_EARNINGS_RELEASE_ENABLED`, `PAYMENT_CANCELLATION_SETTLEMENT_ENABLED` | Disabled until explicitly approved and tested |
| AI | `AI_PROVIDER`, `AI_MODEL`, `AI_PLATFORM_API_KEY`, `AI_USER_KEY_ENCRYPTION_SECRET` | Approved provider; securely generated encryption secret when required |
| AI switches | `AI_RANKING_ENABLED`, `AI_MODERATION_ENABLED`, `AI_MODERATION_MODEL_ENABLED`, `AI_MODERATION_MODEL_SERVICE_URL` | Explicit reviewed choices; external model disabled unless provisioned and verified |
| Temporary administration | `SUPER_ADMIN_EMAIL`, `SUPER_ADMIN_PASSWORD` | Approved isolated bootstrap only; otherwise empty |

Do not use the local sample profile or disable email verification for a hosted staging environment. Keep strong secrets stable across restarts; coordinate rotation before changing encryption keys. Do not start financial jobs or optional AI services without reviewing their effects.

### Local candidate packaging

From the repository root (after configuring a safe isolated local test environment):

```bash
docker build -t marketplace-backend:stage ./backend
docker run --rm --env-file backend/.env -e PORT=8081 -p 8081:8081 marketplace-backend:stage
```

```bash
curl --fail http://localhost:8081/api/health
```

The local environment file must be untracked and must not contain production credentials. A container connecting to a separate local or remote database needs a database address reachable from inside the container; container localhost is not the host database.

---

<a name="vercel"></a>

## ▲ Frontend deployment — Vercel

| Setting | Value |
| --- | --- |
| Source branch | `deploy` (configure as intended hosting branch, not `main`) |
| Framework preset | Vite |
| Root directory | `frontend` |
| Install command | `npm ci` |
| Build command | `npm run build` |
| Output directory | `dist` |
| Node version | Compatible Node 22.x; use reviewed `.nvmrc` and engine constraint |
| SPA navigation | `frontend/vercel.json` fallback |

### Frontend environment configuration

| Variable | Intended value |
| --- | --- |
| `VITE_API_BASE_URL` | Actual Render HTTPS origin followed by `/api/v1` |
| `VITE_WS_URL` | Actual Render WSS endpoint followed by `/ws`, or leave unset if correctly derived |
| `VITE_GOOGLE_CLIENT_ID` | Public OAuth client ID, if enabled |
| `VITE_SEARCH_FIXTURE_MODE` | `false` |
| `VITE_LISTING_FIXTURE_MODE` | `false` |
| `VITE_DISPUTE_FIXTURE_MODE` | `false` |
| `VITE_USE_COMPLETION_MOCK` | `false` |

Vite variables are exposed to the browser and included during the build. Never put MongoDB credentials, JWT secrets, Stripe secret keys, AI secret keys, Brevo keys or Cloudinary secrets into frontend environment variables. Rebuild after changing frontend environment values.

### Coordinated hosting sequence

```mermaid
flowchart TD
  A[Confirm deployment HEAD and staging configuration] --> B[Prepare isolated Atlas database]
  B --> C[Provision Render service and establish backend origin]
  C --> D[Provision Vercel frontend and establish frontend origin]
  D --> E[Finalize exact REST and WebSocket origins]
  E --> F[Redeploy affected services]
  F --> G[Hosted integration verification]
  G --> H{Release gate}
  H -->|Approved| I[Record verified URLs and revision]
  H -->|Issue found| J[Scoped fix PR into deploy]
  J --> F
```

Reserve or determine the expected stable service origins before finalizing cross-service settings. Do not temporarily grant arbitrary CORS origins to work around configuration errors.

---

<a name="external-integrations"></a>

## 🔗 External integrations

| Integration | Hosted acceptance |
| --- | --- |
| Brevo | Registration verification and password reset links use the approved frontend origin; email reaches authorized test inbox |
| Google sign-in | Matching client IDs and registered authorized origin; invalid tokens rejected |
| Cloudinary | Upload/download works; restricted documents remain inaccessible to unauthorized accounts |
| Stripe Test Mode | Signed webhook at backend route `/api/v1/payments/stripe/webhook`; approved success and cancel redirects; backend payment/booking status verified |
| WebSocket/STOMP | Authorized WSS connection, messaging, notifications and reconnection; invalid origin denied |
| Gemini | Approved configuration and safe fallback for missing keys or provider errors |
| CNN moderation | Only claim hosted model inference if optional service is actually deployed, enabled and tested; otherwise record configured fallback |

Stripe success and cancellation URLs use the approved frontend HTTPS origin with `/customer/account/payments/result`. A browser redirect is not proof of successful payment; the application verifies the payment and booking state from the backend.

---

<a name="hosted-verification"></a>

## 🧪 Hosted verification checklist

These checks are **pending** unless marked complete after testing the actual deployment.

- [ ] Confirm frontend and backend deployed revisions and isolated database.
- [ ] Backend build, startup and `/api/health` response; MongoDB separately verified.
- [ ] Frontend production build, landing page, static assets and refresh of login, reset, verification, customer and admin routes.
- [ ] Exact API base URL, REST preflight, denied unapproved origin, WSS authentication and reconnect.
- [ ] Customer/provider registration, email verification, password reset, login, refresh/logout and role restrictions.
- [ ] Provider verification, catalogue, search, booking and availability using real staging API responses.
- [ ] Messaging, notifications and secure Cloudinary upload/download; cross-account access denied.
- [ ] Stripe Test Mode success, cancel, signed webhook, idempotency and verified payment/booking state.
- [ ] Completion, ratings, disputes, admin workflows and authorized AI behavior.
- [ ] Full relevant regression tests on deployment candidate; document failures, skips and limitations.
- [ ] Fresh dependency security scan and documented disposition of outstanding findings.
- [ ] Review logs, secret handling, temporary account cleanup, rollback readiness and handover approval.

Historical QA evidence is maintained on [Testing](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/Testing), including the PR #119 integration handover. The 20 December scan reported 22 unique CVEs; the prior assessment does not establish remediation or present production clearance. Earlier test runs also included scoped failures/skips. Reverify the deployed candidate rather than treating previous QA as fresh hosted evidence.

---

<a name="security-boundaries"></a>

## 🔐 Security and release boundaries

- Restrict the staging environment to approved users and synthetic data; never use real payment credentials or customer records.
- Keep all credentials in authorized secret storage. Never commit `.env`, expose secret values in screenshots, or share credentials in public PRs.
- Enable email verification and server-side authorization; verify denied-role and resource-ownership scenarios.
- Use TLS, exact origins, strong secrets and least-privilege database access. Verify trusted proxy handling and rate limits rather than blindly trusting forwarded headers.
- Store only sanitized evidence in public repository documentation.
- Use approved Test Mode and do not enable real-money flows; explicitly review background jobs before enabling financial settlement.
- Review remaining vulnerabilities and obtain authorized clearance before widening access or claiming production readiness.
- Remove temporary bootstrap credentials and deactivate temporary accounts after authorized setup and testing.

---

<a name="operations"></a>

## 🩺 Operations and rollback

| Symptom | Initial investigation |
| --- | --- |
| Render startup fails | Check build/start logs, port binding, environment variable names, credentials and database reachability |
| API requests fail in browser | Verify HTTPS API base, browser network status, exact CORS origin and required authorization |
| Frontend route returns 404 | Verify Vercel SPA fallback, project root and build artifact |
| Real-time messaging fails | Verify WSS URL, origin allowlist, authentication, network and restart/reconnect behavior |
| Email does not arrive | Check approved sender, Brevo logs and correct frontend links |
| Stripe workflow fails | Confirm matching Test Mode keys and signing secret, webhook events, authorized URLs and backend records |
| Database errors | Confirm staging database target, network access, user permissions and transaction support |

Record exact known-good deployed revisions. If a release fails, stop further rollout, preserve sanitized evidence, assess the cause and restore an approved known-good artifact or configuration where safe. Coordinate database changes separately; never blindly restore or overwrite payment, booking or customer records. Verify the restored service again before resuming access.

---

<a name="github-workflow"></a>

## 🌿 GitHub workflow

- Hosting-specific work originates from the latest `deploy` through short-lived task branches.
- Open scoped pull requests targeting **base: deploy** with test evidence and clearly stated limitations.
- Apply protected-branch rules, required review, latest-revision approval and conversation resolution. The Team Lead is the designated Code Owner and reviewer; PR-only bypass is reserved for authorized exceptional cases.
- Use squash merging for individual reviewed task PRs and delete only the merged temporary task branch.
- Retain `main`, `develop`, `Testing` and `deploy` independently. No deployment-to-main merge is planned.

```bash
git fetch origin
git switch deploy
git pull --ff-only origin deploy
git switch -c chore/deploy-scoped-task
# Apply and verify the intended changes.
git add <reviewed-files>
git commit -m "chore(deploy): describe scoped task"
git push -u origin chore/deploy-scoped-task
```

---

<a name="responsibilities"></a>

## 👥 Deployment responsibilities

| Owner | Deployment coordination |
| --- | --- |
| Sithum Buddhika Jayalal — Team Lead Intern | PR review, branch governance, configuration oversight, verification coordination, release and handover documentation |
| Kalana Dinuja | Backend packaging, Render, database and server configuration support |
| Bimsara Rathnayake | Vercel frontend hosting, frontend environment and SPA verification support |
| Team 409 module owners | Integration-specific evidence and scoped corrections when requested |

Original development ownership and contributions are documented in the engineering and project showcase READMEs. Hosting coordination does not replace those contributions.

---

<a name="handover"></a>

## 🏁 Handover and references

After successful hosting and verification, update the status badges and the **Deployment status and URLs** register, record the exact deployed revisions, mark verified checklist items and document any remaining limitations. Do not add secrets or unsupported claims. No branch integration or full README redesign is required.

### Supporting documentation

- [Project showcase (main)](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/main)
- [Engineering handbook (develop)](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/develop)
- [QA evidence (Testing)](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/Testing)
- [Contribution guidelines](CONTRIBUTING.md) · [Security policy](SECURITY.md)
- [Render Docker](https://render.com/docs/docker) · [Render Web Services](https://render.com/docs/web-services) · [Render health checks](https://render.com/docs/health-checks)
- [Vercel Vite deployment](https://vercel.com/docs/frameworks/frontend/vite) · [Vite environment variables](https://vite.dev/guide/env-and-mode)
- [MongoDB Atlas connectivity](https://www.mongodb.com/docs/atlas/connect-to-database-deployment/) · [Atlas access list](https://www.mongodb.com/docs/atlas/security/ip-access-list/)

---

<div align="center">

**Gamage Recruiters (PVT) Ltd. · Software Engineering Team 409**

**FYXO | Phase 06 — Deployment & Operations**

</div>
