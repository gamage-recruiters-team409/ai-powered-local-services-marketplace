<div align="center">

<img src="docs/deploy-readme-assets/deploy-banner.png" alt="AI-Powered Local Services Marketplace — Deployment & operations handbook" width="100%">


<img src="docs/deploy-readme-assets/Logo.png" alt="Marketplace project logo" width="250">

# 🛠️ AI-Powered Local Services Marketplace

### Deployment & operations handbook

**Gamage Recruiters (PVT) Ltd. · Software Engineering Team 409**

**Team Lead Intern – Software Engineering:** Sithum Buddhika Jayalal

<img alt="Branch: deploy" src="https://img.shields.io/badge/Branch-deploy-B45309?style=flat-square">
<img alt="Stage: Deployment completed" src="https://img.shields.io/badge/Stage-Deployment%20completed-15803D?style=flat-square">
<img alt="Hosting: Live demonstration" src="https://img.shields.io/badge/Hosting-Live%20demonstration-15803D?style=flat-square">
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
<img alt="Hosting Platform: Vercel + Render" src="https://img.shields.io/badge/Hosting%20Platform-Vercel%20%2B%20Render-111827?style=flat-square">
<img alt="Hosted Verification: Completed" src="https://img.shields.io/badge/Hosted%20Verification-Completed-15803D?style=flat-square">

[🏠 Repository](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace) · [🌿 Develop](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/develop) · [🧪 Testing](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/Testing) · [☁️ Deploy](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/deploy) · [🔀 Pull Requests](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/pulls) · [🌐 Live Application](https://fyxo-marketplace.vercel.app/)

</div>

---

> **Final documentation baseline — 31 December 2026.** This branch is the independent Phase 06 deployment and operations baseline for FYXO. The frontend has been deployed on Vercel and the backend on Render, with MongoDB Atlas supporting application persistence. All nine work packages have completed their planned hosted functional verification scopes, including the final WP08 time-dependent auto-confirmation verification. The final security assessments have been completed, with remaining findings, hardening recommendations and release boundaries documented. This branch is retained as the operational handover reference for the hosted project demonstration. Production release clearance is not claimed.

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

The `deploy` branch contains the hosting-specific configuration, deployment integration and operational documentation for the FYXO marketplace. Phase 06 deployment has been completed through this independent branch, with the frontend hosted on Vercel, the backend on Render and application persistence provided by MongoDB Atlas.

The hosted environment serves as the project demonstration and verification environment, using approved test data and Stripe Test Mode.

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

| Deployment record | Current value |
| --- | --- |
| SDLC phase | Phase 06 — Deployment completed |
| Documentation baseline | 31 December 2026 |
| Environment | Hosted project demonstration / staging |
| Frontend hosting | Vercel — deployed |
| Backend hosting | Render — deployed |
| Database | MongoDB Atlas — hosted application persistence |
| Frontend application URL | [FYXO Live Application](https://fyxo-marketplace.vercel.app/) |
| Backend service URL | `https://fyxo-backend.onrender.com` |
| REST API base URL | `https://fyxo-backend.onrender.com/api/v1` |
| Backend health URL | [Backend Health](https://fyxo-backend.onrender.com/api/health) |
| WebSocket endpoint | `wss://fyxo-backend.onrender.com/ws` |
| Deployment source | Independent `deploy` branch |
| Hosted functional verification | Completed — all nine planned work-package scopes |
| Final security assessments | Completed within documented assessment scopes |
| Payment environment | Stripe Test Mode only |
| Release status | Hosted demonstration completed; production clearance not claimed |

> [!IMPORTANT]
> The hosted verification results establish completion of the documented project verification scopes. They do not constitute production security clearance, real-money payment approval or a guarantee of unrestricted commercial readiness. Exact platform deployment revision identifiers, restricted configuration details and operational records are maintained separately from this public README.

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
| Frontend hosting configuration | [PR #123](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/pull/123) — Vercel SPA fallback, Node runtime, environment template and fixture guard reviewed; hosted SPA behavior verified within the assigned frontend scopes |
| Backend runtime configuration | [PR #128](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/pull/128) — merged into `deploy` following F1/F2 corrections |
| Dynamic port binding | `server.port=${PORT:8080}` |
| Backend image packaging | `backend/Dockerfile`, Java 17 multistage build, non-root runtime |
| Build context exclusions | `backend/.dockerignore`, excludes local env files and other generated artifacts |
| Environment templates | `backend/.env.example` and `frontend/.env.example`; placeholder values only |
| Hosted verification | Completed across the nine assigned work-package scopes; supporting evidence retained separately |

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

The reviewed backend packaging task used skipped tests for JAR packaging, not a QA waiver. Frontend PR evidence reports successful build, lint and tests for its reviewed revision.

The historical automated QA results are maintained in the Testing branch. Final hosted functional verification was conducted separately against the deployed demonstration environment, with the completed outcomes and remaining scope limitations documented below.

---

<a name="database"></a>

## 🗄️ MongoDB Atlas — isolated staging

The hosted FYXO demonstration uses MongoDB Atlas for application persistence. MongoDB-backed functional workflows, including listings, bookings, payment records, messaging, service completion and disputes, were exercised during the assigned hosted verification activities.

The following configuration guidance is retained for maintenance and future environment reconstruction:

1. Prepare an approved Atlas deployment that supports the transactions required by the application.
2. Use a dedicated staging database and application database user with only the permissions required.
3. Restrict network access to approved service egress or private connectivity; confirm the actual hosting network requirements.
4. Store the connection string as `MONGODB_URI` in Render's server-side environment configuration.
5. Verify connectivity, indexes, transaction-sensitive operations and correct database selection after startup.

Do not connect the hosted demonstration to the team's original QA database or a real customer database. Do not publish MongoDB connection strings, credentials or internal network information.

---

<a name="render"></a>

## ☁️ Backend deployment — Render

### Deployment service configuration reference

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

Render hosts the FYXO backend using the repository Dockerfile and the independent `deploy` branch. The configuration above is retained for operational maintenance and future redeployments.

When redeploying, confirm that the container binds to the assigned service port and remains reachable through HTTPS. The `/api/health` route provides startup/liveness information; MongoDB connectivity and external integration functionality must be verified separately.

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
| Stripe | `STRIPE_ENABLED`, `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET` | Approved Stripe Test Mode configuration; signed webhook processing |
| Stripe redirects | `STRIPE_CHECKOUT_SUCCESS_URL`, `STRIPE_CHECKOUT_CANCEL_URL` | Approved frontend HTTPS origin with `/customer/account/payments/result` |
| Payment workflow switches | `APP_PAYMENT_CUSTOMER_CHECKOUT_ENABLED`, `APP_PAYMENT_BOOKING_CONFIRMATION_ENABLED`, `APP_PAYMENT_SANDBOX_QA_ENABLED` | Approved Test Mode workflow settings; review before changing the release environment |
| Financial jobs | `PAYMENT_EARNINGS_RECOGNITION_ENABLED`, `PAYMENT_EARNINGS_RELEASE_ENABLED`, `PAYMENT_CANCELLATION_SETTLEMENT_ENABLED` | Disabled unless explicitly approved and tested |
| Provider payout encryption | `PROVIDER_PAYOUT_ENCRYPTION_KEY` | Secure, stable server-side encryption key required for accessing existing encrypted provider payout details |
| Calendar integration | `APP_CALENDAR_FEED_BASE_URL` | Approved hosted backend base URL: `https://fyxo-backend.onrender.com` |
| AI | `AI_PROVIDER`, `AI_MODEL`, `AI_PLATFORM_API_KEY`, `AI_USER_KEY_ENCRYPTION_SECRET` | Approved provider configuration; securely managed encryption secret when required |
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
| Source branch | `deploy` — independent hosted deployment branch |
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
| `VITE_API_BASE_URL` | `https://fyxo-backend.onrender.com/api/v1` |
| `VITE_WS_URL` | `wss://fyxo-backend.onrender.com/ws`, or leave unset if correctly derived from the configured API origin |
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

The hosting sequence above is retained as the operational reference for future redeployments and environment reconstruction. Initial deployment and the planned hosted verification activities have been completed.

Preserve the established service origins when updating cross-service configuration. Do not temporarily grant arbitrary CORS origins to work around configuration errors.

---

<a name="external-integrations"></a>

## 🔗 External integrations

The following table defines the operational acceptance criteria for hosted external integrations. Verified outcomes are documented in the Hosted verification section; conditional and optional integrations must not be assumed to be enabled solely because they appear in this configuration reference.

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

### Final hosted verification — 31 December 2026

The planned hosted functional verification scopes across all nine work packages have been completed against the deployed FYXO demonstration environment.

| Work package | Hosted verification coverage | Status |
| --- | --- | --- |
| WP01 | Authentication, account access and role-based application entry | ✅ Completed |
| WP02 | Assigned account and provider functionality, Cloudinary document handling, access control and retesting | ✅ Completed |
| WP03 | Service listings, catalogue, public/guest UI, provider dashboard and listing wizard, Cloudinary listing media and category administration | ✅ Completed |
| WP04 | Search, discovery, supported filtering and sorting, provider/service navigation and responsive frontend behavior | ✅ Completed within supported scope |
| WP05 | Booking, scheduling, availability and associated hosted functional workflows | ✅ Completed |
| WP06 | Messaging, WebSocket/STOMP connectivity, image attachments, notifications and notification preferences | ✅ Completed |
| WP07 | Stripe Test Mode checkout, payment result page, payment lifecycle and webhook processing | ✅ Completed |
| WP08 | Service completion, Cloudinary completion photos, customer confirmation, auto-confirmation, reviews, ratings, provider replies and moderation | ✅ Completed |
| WP09 | Dispute workflows, assigned administration functionality, authorization and resource-ownership verification | ✅ Completed |

### Deployment integration verification

- [x] Hosted frontend and backend application functionality verified within the assigned work-package scopes.
- [x] Hosted MongoDB-backed application workflows verified.
- [x] Vercel SPA routes, supported navigation and responsive layouts verified.
- [x] Authentication, email-related workflows and assigned access-control scenarios verified.
- [x] Cloudinary document, listing-media and completion-photo workflows verified.
- [x] Hosted WebSocket/STOMP connectivity, messaging and notifications verified.
- [x] Stripe Test Mode checkout and backend payment lifecycle verified.
- [x] Service completion, customer confirmation, reviews and dispute-related workflows verified.
- [x] Final passive security, dependency and authorization assessments completed.
- [x] Supporting functional verification evidence organized in the designated project evidence folders.

### Payment lifecycle confirmation

The final hosted WP07 verification confirmed the following application states:

| Component | Verified state |
| --- | --- |
| Payment | `CAPTURED` |
| Booking | `CONFIRMED` |
| Stripe webhook | `PROCESSED` |

Payment verification was conducted exclusively in Stripe Test Mode. Real-money processing and production financial settlement are outside this verification scope.

### Service completion auto-confirmation

The final WP08 time-dependent verification was successfully completed on 31 December 2026.

- The provider marked the service completed on 29 December 2026 at 06:25 AM.
- The 48-hour confirmation period expired on 31 December 2026 at 06:25 AM without customer action.
- The scheduled background job automatically confirmed the booking at approximately 06:38 AM.
- The completed status was reflected in both customer and provider views.
- The customer review option became available following automatic confirmation.

Automatic confirmation was recorded during scheduled background job execution, approximately 13 minutes after the 48-hour countdown expired.

### Verification limitations

- WP04 verification covers supported search and filter behavior only. Unsupported filter combinations, disabled controls and location-dependent behavior remain documented limitations.
- Optional external CNN model inference is not represented as hosted-verified unless its service deployment and model execution are separately evidenced.
- Historical automated QA test results are maintained in the Testing branch and are not represented as a fresh full regression execution against every hosted revision.
- Security assessment completion does not imply that every reported vulnerability has been remediated.
- Exact platform deployment revisions and the final controlled cleanup outcomes are maintained through the operational handover records.

Historical QA records, including PR #112 dependency remediation, PR #119 payment integration verification, the 235/235 backend tests, 102/102 Vitest tests and JMeter performance evidence covering 5,000 records, are documented in the [Testing branch](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/Testing).

Detailed hosted verification screenshots, test-record references and security assessment reports are retained in the designated project evidence folders.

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

### Final hosted security assessment

The final security verification activities included hosted passive security assessment, authorization and resource-ownership verification, and frontend/backend dependency assessment.

| Assessment area | Final status |
| --- | --- |
| Hosted passive security assessment | Completed; findings and applicability documented in the restricted assessment evidence |
| Authorization and access control | Completed; assigned role restrictions and resource-ownership scenarios verified |
| Backend dependency assessment | Completed; remaining reported vulnerabilities evaluated against dependency versions and application usage |
| Frontend dependency assessment | Completed; runtime and development-tooling findings distinguished |
| Security evidence | Organized in the designated project evidence folders |
| Production security clearance | Not claimed |

### Remaining security hardening considerations

- Review Content Security Policy, browser security headers and other applicable frontend hardening recommendations.
- Review browser-side authentication token storage and the associated exposure boundaries.
- Evaluate remaining dependency vulnerabilities and apply compatible security upgrades through reviewed changes.
- Restrict database network access further where supported by the hosting architecture.
- Review rate limiting, trusted proxy configuration, monitoring and operational secret management before any production rollout.
- Continue periodic dependency scanning and security regression verification.

The assessments were performed within defined project verification scopes. Passive scanning and scoped authorization checks do not constitute a comprehensive penetration test or a guarantee that the application is free from vulnerabilities.

Detailed findings, applicability decisions and supporting evidence are referenced through the [Testing branch](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/Testing) and the restricted project handover records.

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

### Pre-cleanup backup and data retention

The hosted demonstration uses MongoDB Atlas Free Tier, where managed cloud backup snapshots are unavailable under the current configuration. A compressed MongoDB Database Tools `mongodump` archive was created on 31 December 2026 as the pre-cleanup database backup alternative.

The backup process completed successfully, and archive integrity information, including its SHA-256 checksum, was recorded in the restricted operational backup records.

Isolated restoration and write-consistency verification are required before the backup is accepted for cleanup purposes. Restoration testing must never target or overwrite the live hosted database.

Test-data cleanup is governed by the following requirements:

- Obtain Team Lead approval before modifying or removing any test records.
- Complete backup integrity and isolated restoration verification before cleanup.
- Review account and record dependencies before deactivation or removal.
- Prefer supported application-level operations over direct database manipulation.
- Retain required booking, payment, refund, webhook, dispute and audit history.
- Preserve required demonstration accounts and associated records.
- Record approved actions and verify application functionality after cleanup.

The MongoDB archive does not independently back up Cloudinary media files, Stripe-side records, hosting environment secrets or external service configuration.

Backup files, credentials, internal paths, restoration evidence and detailed cleanup records are maintained separately in authorized restricted storage and are not published in this repository.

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
| Bimsara Rathnake | Vercel frontend hosting, frontend environment and SPA verification support |
| Team 409 module owners | Integration-specific evidence and scoped corrections when requested |

Original development ownership and contributions are documented in the engineering and project showcase READMEs. Hosting coordination does not replace those contributions.

---

<a name="handover"></a>

## 🏁 Handover and references

As of 31 December 2026, Phase 06 deployment and the planned hosted functional verification scopes have been completed. The `deploy` branch serves as the final deployment and operations reference for the FYXO project handover.

The hosted application URLs, deployment architecture, environment configuration references, integration verification outcomes, security assessment findings and known operational limitations are documented in this README and the supporting branch documentation.

Final database backup verification, authorized test-data cleanup and associated operational records are managed separately through the controlled handover process. The hosted demonstration remains subject to the security and release boundaries documented above and is not represented as a production-cleared commercial service.

All four permanent branches are retained independently. No deployment-to-main merge is required.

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
