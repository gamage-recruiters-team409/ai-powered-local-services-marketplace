<div align="center">

<img src="docs/readme-assets/branch-banner.png" alt="AI-Powered Local Services Marketplace — Development & integration reference" width="100%">

</p>

<img src="docs/readme-assets/Logo.png" alt="Marketplace project logo" width="250">

# 🛠️ AI-Powered Local Services Marketplace

### Development & integration reference

**Gamage Recruiters (PVT) Ltd. · Software Engineering Team 409**

**Team Lead Intern – Software Engineering:** Sithum Buddhika Jayalal

<img alt="Branch: develop" src="https://img.shields.io/badge/Branch-develop-0D9488?style=flat-square">
<img alt="Stage: QA baseline integrated" src="https://img.shields.io/badge/Stage-QA%20baseline%20integrated-15803D?style=flat-square">
<img alt="Hosting: Deployed" src="https://img.shields.io/badge/Hosting-Deployed-15803D?style=flat-square">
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
<img alt="AI: Gemini + CNN" src="https://img.shields.io/badge/AI-Gemini%20%2B%20CNN-7C3AED?style=flat-square">
<img alt="Hosting Platform: Vercel + Render" src="https://img.shields.io/badge/Hosting%20Platform-Vercel%20%2B%20Render-111827?style=flat-square">
<img alt="Hosted Verification: Completed" src="https://img.shields.io/badge/Hosted%20Verification-Completed-15803D?style=flat-square">

[🏠 Repository](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace) · [🌿 Develop](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/develop) · [🧪 Testing](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/Testing) · [🚀 Deploy](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/deploy) · [🔀 Pull Requests](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/pulls) · [🌐 Live Application](https://fyxo-marketplace.vercel.app/)

</div>

---

> **Final documentation baseline — 31 December 2026.** The reviewed QA baseline from `Testing` has been successfully integrated into `develop`, which remains the engineering integration and technical reference baseline of the FYXO project. Frontend and backend deployment has been completed through the independent `deploy` branch on Vercel and Render. All nine work packages have completed their planned hosted functional verification scopes, and the final security assessments have been completed. Known limitations, security hardening recommendations and operational release boundaries are retained in the respective branch documentation.
>
> **Live application:** [FYXO Marketplace](https://fyxo-marketplace.vercel.app/)

<a name="contents"></a>

## 📌 Table of Contents

|                                                                          |                                                                                          |
| ------------------------------------------------------------------------ | ---------------------------------------------------------------------------------------- |
| 01. [✨ Project at a glance](#project-at-a-glance)                       | 12. [🤖 AI-assisted capabilities](#ai-assisted-capabilities)                             |
| 02. [🎯 Business objectives](#business-objectives)                       | 13. [🚀 Run locally](#run-locally)                                                       |
| 03. [🎯 Purpose of this branch](#purpose-of-this-branch)                 | 14. [🌿 GitHub governance and branch lifecycle](#github-governance-and-branch-lifecycle) |
| 04. [🌐 Project overview](#project-overview)                             | 15. [👨‍💻 Team 409 — ownership and contributions](#team-409--ownership-and-contributions)  |
| 05. [🏗️ Architecture](#architecture)                                     | 16. [🗺️ Complete SDLC journey](#complete-sdlc-journey)                                   |
| 06. [📁 Repository map](#repository-map)                                 | 17. [🎨 UI/UX design showcase](#uiux-design-showcase)                                    |
| 07. [🔧 Development integration guide](#development-integration-guide)   | 18. [📊 Quality and delivery status](#quality-and-delivery-status)                       |
| 08. [🧭 Frontend route registry](#frontend-route-registry)               | 19. [🚀 Deployment roadmap](#deployment-roadmap)                                         |
| 09. [🗂️ Backend controller catalogue](#backend-controller-catalogue)     | 20. [🔐 Security and release boundaries](#security-and-release-boundaries)               |
| 10. [🧩 Functional work packages](#functional-work-packages)             | 21. [📚 Documentation & acknowledgements](#documentation--acknowledgements)              |
| 11. [🔗 Cross-work-package integration](#cross-work-package-integration) | 22. [🏁 Final handover statement](#final-handover-statement)                             |

---

<a name="project-at-a-glance"></a>

## ✨ Project at a glance

<table>
<tr>
<td align="center" width="33%"><h2>9</h2>🧩 Functional work packages</td>
<td align="center" width="33%"><h2>6</h2>🤖 AI feature responsibilities</td>
<td align="center" width="33%"><h2>8</h2>👥 User & administration roles</td>
</tr>
<tr>
<td align="center"><h2>6</h2>🗺️ SDLC phases after initiation</td>
<td align="center"><h2>4</h2>📚 Branch documentation views</td>
<td align="center"><h2>2</h2>☁️ Hosting platforms</td>
</tr>
</table>

> [!NOTE]
> These figures describe the project scope and documentation structure, not a certification that every feature or production environment is complete.

---

<a name="business-objectives"></a>

## 🎯 Business objectives

- 🔎 **Discover with confidence** — connect customers with relevant services and provider information.
- 🪪 **Build marketplace trust** — establish verification and role-scoped access rather than assuming every account is trusted.
- 📅 **Coordinate the service journey** — move from discovery through bookings, communication, payment and completion.
- 💳 **Keep financial workflows traceable** — record authorized payment and provider-earnings activity.
- ⚖️ **Support accountability** — enable reviews, complaints, disputes and authorized intervention.
- 🤖 **Apply AI with safeguards** — assist users and administrators without replacing required human decisions.

---

<a name="purpose-of-this-branch"></a>

## 🎯 Purpose of this branch

The `develop` branch is the collaborative engineering integration and technical reference baseline of the FYXO project.

The reviewed QA baseline from `Testing` has been successfully integrated into `develop`. This branch preserves the integrated implementation, module boundaries, dependency contracts, frontend route registry, backend controller catalogue, implementation standards and development guidance.

The dedicated `deploy` branch independently maintains hosting-specific configuration and operational documentation. The `Testing` branch remains the reference for historical QA evidence, final hosted verification and security assessment outcomes.

Following the completion of the internship project's planned engineering and verification activities, future development and maintenance should continue through appropriately scoped, reviewed pull requests under the established repository governance.

---

<a name="project-overview"></a>

## 🌐 Project overview

The marketplace connects people looking for local services with independent or business service providers. Instead of treating search, booking, payment and after-service support as unrelated systems, it joins them into a single lifecycle: discover suitable services, establish trust, request time, confirm a booking, communicate, pay, complete the service, review the experience and resolve problems if needed.

The project was designed as a company-operated marketplace. The platform provides administrative controls, verified-provider workflows, payment and payout tracking, notifications and dispute handling. Selected AI assistance improves discovery and reduces manual effort while leaving consequential decisions to authorized users.

| Stakeholder          | Challenge                                                       | Marketplace solution                                                                                  |
| -------------------- | --------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------- |
| Customer             | Fragmented provider discovery and uncertain trust               | Search, comparison, verification indicators, listing information and booking history                  |
| Provider             | Manual coordination, inconsistent exposure and payment tracking | Profile and catalogue management, availability/calendar, booking requests, conversations and earnings |
| Marketplace operator | Difficult oversight of quality, complaints, payments and abuse  | Role-scoped verification, admin queues, moderation, disputes, finance, analytics and audit records    |

<a name="user-roles"></a>

### 👥 User roles

| Role          | Primary capabilities                                                                                                                              |
| ------------- | ------------------------------------------------------------------------------------------------------------------------------------------------- |
| Guest         | Browse public listings, categories, provider profiles and search; sign up or sign in                                                              |
| Customer      | Manage account, discover providers, schedule/book, message, pay, confirm completion, review and dispute                                           |
| Provider      | Onboard and verify, manage profile/listings, set availability, handle bookings, communicate, record completion, view earnings and request payouts |
| Admin         | Marketplace operations, provider verification, categories, users, dispute and oversight functions subject to permissions                          |
| Support admin | Scoped support operations and authorized case workflows                                                                                           |
| Moderator     | Review reported content and moderation cases; AI outputs remain advisory                                                                          |
| Finance admin | Scoped finance, transaction, refund, reconciliation and payout actions                                                                            |
| Super admin   | Elevated administration and privileged settings/account management within server-side authorization                                               |

The frontend presentation is not an authorization boundary; backend permissions determine which actions are allowed.

---

<a name="architecture"></a>

## 🏗️ Architecture

The backend is a **layered modular monolith**, not nine separately deployed microservices. React feature modules share routing, API configuration, authentication and UI primitives. MongoDB persists application data. External services are accessed through backend integrations; the optional AI-004 inference process is separate.

```mermaid
flowchart TD
  G[Guest] --> UI[React SPA]
  C[Customer] --> UI
  P[Provider] --> UI
  A[Administration] --> UI
  UI -->|REST JSON / JWT| API[Spring Boot controllers and security]
  UI <-->|STOMP / WebSocket| RT[Realtime messaging]
  API --> DOMAIN[Module services and domain policies]
  RT --> DOMAIN
  DOMAIN --> REPO[Spring Data repositories]
  REPO --> DB[(MongoDB)]
  DOMAIN --> PAY[Stripe]
  DOMAIN --> FILE[Cloudinary]
  DOMAIN --> MAIL[Brevo]
  DOMAIN --> AI[AI gateway / provider]
  DOMAIN -. optional .-> MOD[AI-004 FastAPI]
  PAY -->|Signed webhook| API
```

<a name="technology-choices"></a>

### 🛠️ Technology choices

| Layer          | Technologies in reviewed baseline                                            | Purpose                                                      |
| -------------- | ---------------------------------------------------------------------------- | ------------------------------------------------------------ |
| UI             | React 19.3.1, React Router 7.18.7, Vite 8.3.5 (lockfile), Axios 1.20.0       | SPA, navigation, frontend API integration                    |
| Mapping        | Leaflet 1.9.4                                                                | Map-based discovery UI where supported                       |
| Backend        | Java 17, Spring Boot 3.5.16, Spring Web, Spring Security, validation         | API, business rules, access control                          |
| Persistence    | MongoDB, Spring Data MongoDB; driver override 5.17.0                         | Documents, indexing, transactions on replica sets            |
| Authentication | JWT access and refresh tokens, Google ID token support                       | Authenticated sessions and identity verification             |
| Messaging      | Spring WebSocket, STOMP client 7.5.0 (lockfile)                              | Realtime conversations and notification updates              |
| Payments       | Stripe Checkout and signed webhooks                                          | Test-mode payment verification and financial records         |
| Files          | Cloudinary                                                                   | Media and authorized document operations                     |
| Email          | Brevo and development sender                                                 | Account verification, password recovery and message delivery |
| AI             | Shared Java gateway, Gemini adapter; Python FastAPI/CNN inference optional   | AI-assisted generation/discovery/moderation                  |
| Quality        | JUnit/Spring tests, Testcontainers, Vitest, Testing Library, ESLint, Postman | Regression, integration, API and UI testing                  |
| Hosting | Vercel + Render | Successfully deployed and verified within the hosted demonstration scope |

Frontend versions use the reviewed lockfile; declared Vite ^8.3.4 and STOMP ^7.1.1 resolve to 8.3.5 and 7.5.0 respectively. Backend versions use the reviewed Maven manifest; resolve the dependency graph for the deployment candidate.

<a name="marketplace-lifecycle"></a>

### 🔄 Marketplace lifecycle

```mermaid
flowchart LR
  D[Discover] --> V[Compare provider]
  V --> B[Request booking]
  B --> P{Provider response}
  P -->|Accepted| K[Payment when required]
  P -->|Declined or withdrawn| X[Close or revise request]
  K --> S[Confirmed booking]
  S --> E[Service delivery]
  E --> F[Completion and confirmation]
  F --> R[Review and rating]
  F --> Q[Issue or dispute]
  Q --> A[Authorized resolution]
  F --> H[Eligible earnings / payout flow]
```

Typical successful path, not an exhaustive state machine. Cancellation, reschedule, recurring booking, refund and dispute paths have separate module policies.

<a name="conceptual-data-relationships"></a>

### 🗄️ Conceptual data relationships

```mermaid
erDiagram
  USER ||--o| CUSTOMER_PROFILE : owns
  USER ||--o| PROVIDER_PROFILE : owns
  PROVIDER_PROFILE ||--o{ LISTING : offers
  CATEGORY ||--o{ LISTING : classifies
  CUSTOMER_PROFILE ||--o{ BOOKING : requests
  LISTING ||--o{ BOOKING : booked_for
  BOOKING ||--o{ PAYMENT : has
  BOOKING ||--o| COMPLETION : records
  BOOKING ||--o{ REVIEW : may_receive
  BOOKING ||--o{ DISPUTE : may_have
  CONVERSATION ||--o{ MESSAGE : contains
  USER ||--o{ NOTIFICATION : receives
  PROVIDER_PROFILE ||--o{ VERIFICATION : submits
  PROVIDER_PROFILE ||--o{ PAYOUT : requests
```

Conceptual relationships only: MongoDB uses document references, embedded values and indexes as defined by module repositories; this is not an exact persisted schema or cardinality contract.

---

<a name="repository-map"></a>

## 📁 Repository map

```text
.
├── .github/                         # CODEOWNERS, issue and PR templates
├── backend/
│   ├── .env.example
│   ├── pom.xml
│   ├── src/main/java/com/gamagerecruiters/marketplace/
│   │   ├── common/
│   │   ├── config/
│   │   └── modules/
│   ├── src/main/resources/
│   └── src/test/
├── frontend/
│   ├── .env.example
│   ├── package.json / package-lock.json
│   ├── public/
│   ├── src/
│   │   ├── app/
│   │   ├── assets/
│   │   ├── features/
│   │   ├── routes/
│   │   └── shared/
│   └── tests/
├── services/ai-moderation-service/
├── docs/
├── postman/
├── scripts/
├── docker-compose.yml
├── CONTRIBUTING.md
├── SECURITY.md
└── README.md
```

---

<a name="development-integration-guide"></a>

## 🔧 Development integration guide

<a name="module-boundaries-and-dependency-contracts"></a>

### 🔗 Module boundaries and dependency contracts

| Work package | Backend modules                                                                    | Frontend feature areas                                                                            | Downstream contract                                                            |
| ------------ | ---------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------ |
| WP01         | auth, customer, ai                                                                 | auth, customer-account, ai                                                                        | principal, role, account status and identity for every protected module        |
| WP02         | provider, verification                                                             | provider-onboarding                                                                               | provider eligibility and approved profiles for public listings                 |
| WP03         | catalog, listing                                                                   | listings                                                                                          | active categories, published listings, pricing/media for search and booking    |
| WP04         | search                                                                             | search-discovery                                                                                  | search visibility, provider/listing identifiers and comparison views           |
| WP05         | booking, availability                                                              | booking-scheduling                                                                                | valid time slots and booking lifecycle for messaging/payment/completion        |
| WP06         | messaging, notification                                                            | messaging-notifications                                                                           | authenticated participants and events; delivery does not override domain state |
| WP07         | payment, earnings, finance                                                         | payments-earnings, finance-admin                                                                  | authoritative payment and financial status; signed webhook reconciliation      |
| WP08         | completion, review                                                                 | completion-reviews                                                                                | completion and rating evidence, dispute and financial eligibility handoff      |
| WP09         | dispute, moderation, admin, adminusers, analytics, audit, announcement, operations | disputes, disputes-admin, moderation, admin-console, admin-users, support-operations, super-admin | scoped decisions, moderation, operator analytics and audit                     |

This table maps primary responsibility, not exclusive ownership of every cross-cutting package.

<a name="backend-layering"></a>

### 🏛️ Backend layering

```mermaid
flowchart LR
  C[Controller / DTO] --> S[Service and policy]
  F[Security filter / principal] --> C
  S --> R[Repository]
  S --> I[Integration adapter]
  R --> M[(MongoDB)]
  S --> E[Domain event / notification]
```

Controllers validate request shape and use authenticated principals; services enforce business rules and state transitions; repositories encapsulate data access; adapters isolate external systems. Shared behavior belongs in common or config when genuinely cross-cutting. Never move domain authorization to UI or trust caller-supplied identity.

<a name="api-navigation-base-paths"></a>

### 🌐 API navigation (base paths)

All paths below are relative to /api/v1 unless stated otherwise. These are controller mapping groups, not an exhaustive contract; inspect HTTP method annotations, DTOs, validation and authorization before consuming them.

| Domain                | Selected mapping groups                                                                                                        |
| --------------------- | ------------------------------------------------------------------------------------------------------------------------------ |
| Auth/customer         | /auth, /users, /customers/me, /customers/me/favorites, /locations/districts                                                    |
| Provider/verification | /providers, /providers/me, /providers/me/verification, /admin/provider-verifications                                           |
| Listings/catalog      | /listings, /categories, /admin/listings, /admin/categories                                                                     |
| Discovery             | /search, /providers                                                                                                            |
| Booking/availability  | /bookings, /bookings/series, /bookings/calendar, /availability, /calendar/feed                                                 |
| Payment/finance       | /payments, /payments/stripe, /provider/earnings, /provider/payouts, /admin/transactions, /admin/reconciliation, /admin/refunds |
| Completion/review     | /bookings/{bookingId}/completion, /reviews, /admin/reviews                                                                     |
| Dispute/admin         | /disputes, /admin/disputes, /admin/users, /admin/moderation, /admin/analytics, /admin/audit-logs, /admin/operations            |
| AI                    | /ai/listings, /ai/disputes, /users/me/ai-key                                                                                   |
| Health/realtime       | GET /api/health (outside v1); /ws (STOMP endpoint)                                                                             |

<a name="integration-scenarios"></a>

### 🔄 Integration scenarios

```mermaid
sequenceDiagram
  participant U as Customer
  participant FE as React
  participant B as Booking API
  participant P as Payment API
  participant S as Stripe
  participant DB as MongoDB
  U->>FE: Choose provider and slot
  FE->>B: Submit request
  B->>DB: Persist valid booking
  Note over B,DB: Provider accepts through authorized workflow
  FE->>P: Start checkout
  P->>S: Create test Checkout session
  S-->>U: Hosted payment
  S->>P: Signed checkout event
  P->>DB: Reconcile payment and booking
  FE->>P: Query authoritative result
```

Browser redirects are presentation, not proof of successful payment. Webhook and backend state determine the recorded outcome. For case-specific details consult WP07 runbooks.

<a name="implementation-standards-and-review"></a>

### 📏 Implementation standards and review

- Validate inputs using DTOs and service invariants. Protect ownership and role checks, not just route access.
- Keep public discovery criteria synchronized with provider eligibility and publish status.
- Use explicit transactional boundaries where cross-collection updates must be atomic; test concurrency on replica sets.
- Protect document/media access, validate file types and limits, avoid leaking private storage URLs.
- Preserve payment idempotency and signed event handling; review retry/cancellation and scheduled recovery paths.
- Handle asynchronous loading, empty, error and retry UI states; keep shared components consistent.
- Do not replace API failures with silent fixtures; local fixtures must be explicit and never enabled in hosted environments.
- Treat AI output as untrusted; constrain requests and retain human decision paths.
- Document API/model/config changes, run targeted and relevant integration tests, attach evidence and request review; use one actionable PR per coherent change.

<a name="local-troubleshooting"></a>

### 🩺 Local troubleshooting

| Symptom                       | Check                                                                                                 |
| ----------------------------- | ----------------------------------------------------------------------------------------------------- |
| App fails at startup          | Java version, required secrets, MongoDB URI/network, indexes; inspect sanitized logs                  |
| Transaction failure           | Verify replica set and correct database; standalone compose is not enough                             |
| 401/403                       | Auth token, role, account status and resource ownership; don't disable controls                       |
| Browser CORS or WS failure    | API URL, allowed origins, WebSocket endpoint and token                                                |
| No email                      | Development sender is default; real Brevo sender and approved QA inbox required                       |
| Search shows samples          | Disable VITE_SEARCH_FIXTURE_MODE, rebuild/restart                                                     |
| Stripe checkout fails         | Test mode settings, approved redirect destinations, signed webhook endpoint and server logs           |
| AI unavailable                | Feature flags, configured provider and bounded failure behavior; CNN needs separate service artifacts |
| Docker integration test fails | Docker daemon and Testcontainers availability; don't claim a skipped test passed                      |

<a name="dependency-baseline"></a>

### 📦 Dependency baseline

| Dependency override     | Testing source version |
| ----------------------- | ---------------------- |
| Spring Boot parent      | 3.5.16                 |
| Tomcat                  | 10.1.63                |
| MongoDB driver          | 5.17.0                 |
| HttpClient5 / HttpCore5 | 5.6.6 / 5.4.4          |
| Log4j2                  | 2.25.5                 |
| Jackson BOM             | 2.21.5                 |
| Commons Lang3           | 3.18.0                 |

These are current manifest values, not the earlier initial upgrade proposal. Maintain compatibility with Java 17 and Boot 3.5.16 unless a reviewed upgrade changes the baseline. Resolve the actual dependency graph and run scans; explicit version pins are not proof of remediation.

---

<a name="frontend-route-registry"></a>

## 🧭 Frontend route registry

Declared string paths grouped by source file at the reviewed baseline. These include relative child paths, development-only previews and catch-all declarations, not a list of guaranteed public production URLs. Authorization must be evaluated on the backend.

<details>
<summary>🧭 <code>authRoutes.jsx</code> — 8 literal path declarations</summary>

**Source:** [frontend/src/features/auth/routes/authRoutes.jsx](frontend/src/features/auth/routes/authRoutes.jsx)

- `/dev/auth-preview`
- `/login`
- `/register`
- `/check-email`
- `/verify-email`
- `/forgot-password`
- `/reset-password`
- `/change-password`

</details>

<details>
<summary>🧭 <code>bookingRoutes.jsx</code> — 6 literal path declarations</summary>

**Source:** [frontend/src/features/booking-scheduling/routes/bookingRoutes.jsx](frontend/src/features/booking-scheduling/routes/bookingRoutes.jsx)

- `/customer/bookings`
- `/customer/bookings/:bookingId`
- `/customer/bookings/series/:seriesId`
- `/customer/book/:listingId`
- `/customer/book/:listingId/details`
- `/customer/bookings/:bookingId/request-sent`

</details>

<details>
<summary>🧭 <code>providerBookingRoutes.jsx</code> — 3 literal path declarations</summary>

**Source:** [frontend/src/features/booking-scheduling/routes/providerBookingRoutes.jsx](frontend/src/features/booking-scheduling/routes/providerBookingRoutes.jsx)

- `/provider/bookings`
- `/provider/bookings/:bookingId`
- `/provider/availability`

</details>

<details>
<summary>🧭 <code>completionRoutes.jsx</code> — 4 literal path declarations</summary>

**Source:** [frontend/src/features/completion-reviews/routes/completionRoutes.jsx](frontend/src/features/completion-reviews/routes/completionRoutes.jsx)

- `/provider/reviews`
- `/dev/completion-preview`
- `/dev/customer/completion-preview`
- `/dev/provider/completion-preview`

</details>

<details>
<summary>🧭 <code>disputeRoutes.jsx</code> — 3 literal path declarations</summary>

**Source:** [frontend/src/features/disputes/routes/disputeRoutes.jsx](frontend/src/features/disputes/routes/disputeRoutes.jsx)

- `/provider/disputes`
- `/provider/disputes/new`
- `/provider/disputes/:disputeId`

</details>

<details>
<summary>🧭 <code>adminRoutes.jsx</code> — 2 literal path declarations</summary>

**Source:** [frontend/src/features/disputes-admin/routes/adminRoutes.jsx](frontend/src/features/disputes-admin/routes/adminRoutes.jsx)

- `*`
- `select-role`

</details>

<details>
<summary>🧭 <code>listingRoutes.jsx</code> — 3 literal path declarations</summary>

**Source:** [frontend/src/features/listings/routes/listingRoutes.jsx](frontend/src/features/listings/routes/listingRoutes.jsx)

- `/provider/listings`
- `/provider/listings/new`
- `/provider/listings/:listingId/edit`

</details>

<details>
<summary>🧭 <code>providerMessagingRoutes.jsx</code> — 4 literal path declarations</summary>

**Source:** [frontend/src/features/messaging-notifications/routes/providerMessagingRoutes.jsx](frontend/src/features/messaging-notifications/routes/providerMessagingRoutes.jsx)

- `/provider/messages`
- `/provider/messages/conversations/:conversationId`
- `/provider/messages/:bookingId`
- `/provider/notifications`

</details>

<details>
<summary>🧭 <code>paymentsEarningsRoutes.jsx</code> — 4 literal path declarations</summary>

**Source:** [frontend/src/features/payments-earnings/routes/paymentsEarningsRoutes.jsx](frontend/src/features/payments-earnings/routes/paymentsEarningsRoutes.jsx)

- `/provider/earnings`
- `/provider/earnings/itemized`
- `/provider/earnings/payout-history`
- `/provider/earnings/payout-history/:payoutId/statement`

</details>

<details>
<summary>🧭 <code>providerRoutes.jsx</code> — 2 literal path declarations</summary>

**Source:** [frontend/src/features/provider-onboarding/routes/providerRoutes.jsx](frontend/src/features/provider-onboarding/routes/providerRoutes.jsx)

- `/provider/profile`
- `/provider/verification`

</details>

<details>
<summary>🧭 <code>customerRoutes.jsx</code> — 20 literal path declarations</summary>

**Source:** [frontend/src/routes/customer/customerRoutes.jsx](frontend/src/routes/customer/customerRoutes.jsx)

- `/customer/account/favorites`
- `/customer/account/profile`
- `/customer/account/addresses`
- `/customer/account/settings`
- `/customer/account/deactivate`
- `/customer/account/payments`
- `/customer/account/payments/:paymentId/receipt`
- `/customer/account/payments/:paymentId/refunds`
- `/customer/account/payments/result`
- `/customer/notifications`
- `/customer/messages`
- `/customer/messages/new`
- `/customer/messages/conversations/:conversationId`
- `/customer/messages/:bookingId`
- `/customer/disputes`
- `/customer/disputes/:disputeId`
- `/customer/reviews`
- `/customer/reviews/new/:bookingId`
- `/customer/reviews/:reviewId/edit`
- `/customer/payments/checkout/:bookingId`

</details>

<details>
<summary>🧭 <code>router.jsx</code> — 6 literal path declarations</summary>

**Source:** [frontend/src/routes/router.jsx](frontend/src/routes/router.jsx)

- `/`
- `/search`
- `/search/ai`
- `/categories`
- `/providers/:providerId`
- `*`

</details>

---

<a name="backend-controller-catalogue"></a>

## 🗂️ Backend controller catalogue

Source navigation index from the reviewed Java tree. Controller names are not endpoint or permission contracts; read the annotations, service checks and integration tests.

| Domain package            | Controller source files                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                 |
| ------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 🗂️ shared / configuration | [HealthController](backend/src/main/java/com/gamagerecruiters/marketplace/common/health/HealthController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                          |
| 🗂️ admin                  | [AdminAccessController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/admin/controller/AdminAccessController.java) · [AdminAccountController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/admin/controller/AdminAccountController.java) · [AdminAnalyticsController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/admin/controller/AdminAnalyticsController.java) · [AdminAuditLogController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/admin/controller/AdminAuditLogController.java) · [AdminDashboardController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/admin/controller/AdminDashboardController.java) · [AdminProviderAnalyticsController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/admin/controller/AdminProviderAnalyticsController.java) · [AdminReportsController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/admin/controller/AdminReportsController.java) · [PlatformSettingsController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/admin/controller/PlatformSettingsController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                       |
| 🗂️ adminusers             | [AdminUsersController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/adminusers/controller/AdminUsersController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  |
| 🗂️ ai                     | [AiDisputeController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/ai/controller/AiDisputeController.java) · [AiListingController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/ai/controller/AiListingController.java) · [AiApiKeyController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/ai/credentials/controller/AiApiKeyController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                    |
| 🗂️ announcement           | [AdminAnnouncementController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/announcement/controller/AdminAnnouncementController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  |
| 🗂️ auth                   | [AuthController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/auth/controller/AuthController.java) · [UserController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/auth/controller/UserController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                             |
| 🗂️ availability           | [AvailabilityController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/availability/controller/AvailabilityController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                            |
| 🗂️ booking                | [BookingBlockDateController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/booking/controller/BookingBlockDateController.java) · [BookingBrowseController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/booking/controller/BookingBrowseController.java) · [BookingCalendarController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/booking/controller/BookingCalendarController.java) · [BookingCancellationController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/booking/controller/BookingCancellationController.java) · [BookingController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/booking/controller/BookingController.java) · [BookingCustomerNameController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/booking/controller/BookingCustomerNameController.java) · [BookingDecisionController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/booking/controller/BookingDecisionController.java) · [BookingQueryController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/booking/controller/BookingQueryController.java) · [BookingRescheduleController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/booking/controller/BookingRescheduleController.java) · [BookingSeriesController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/booking/controller/BookingSeriesController.java) · [BookingSlotController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/booking/controller/BookingSlotController.java) · [CalendarFeedController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/booking/controller/CalendarFeedController.java) |
| 🗂️ catalog                | [AdminCategoryController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/catalog/controller/AdminCategoryController.java) · [CategoryController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/catalog/controller/CategoryController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                             |
| 🗂️ completion             | [ServiceCompletionController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/completion/controller/ServiceCompletionController.java) · [CompletionPhotoController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/completion/photo/CompletionPhotoController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      |
| 🗂️ customer               | [CustomerController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/customer/controller/CustomerController.java) · [CustomerFavouriteController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/customer/controller/CustomerFavouriteController.java) · [DistrictController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/customer/controller/DistrictController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                |
| 🗂️ dispute                | [AdminDisputeController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/dispute/controller/AdminDisputeController.java) · [DisputeController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/dispute/controller/DisputeController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                 |
| 🗂️ finance                | [FinanceAdminController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/finance/controller/FinanceAdminController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                 |
| 🗂️ listing                | [AdminListingModerationController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/listing/controller/AdminListingModerationController.java) · [ListingController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/listing/controller/ListingController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                             |
| 🗂️ messaging              | [MessagingController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/messaging/controller/MessagingController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     |
| 🗂️ moderation             | [ModerationController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/moderation/controller/ModerationController.java) · [ReportController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/moderation/controller/ReportController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                 |
| 🗂️ notification           | [NotificationController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/notification/controller/NotificationController.java) · [NotificationPreferencesController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/notification/controller/NotificationPreferencesController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                       |
| 🗂️ operations             | [OperationsController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/operations/controller/OperationsController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  |
| 🗂️ payment                | [AdminPayoutController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/payment/controller/AdminPayoutController.java) · [AdminReconciliationExportController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/payment/controller/AdminReconciliationExportController.java) · [AdminRefundController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/payment/controller/AdminRefundController.java) · [AdminTransactionController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/payment/controller/AdminTransactionController.java) · [CustomerCheckoutController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/payment/controller/CustomerCheckoutController.java) · [PaymentController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/payment/controller/PaymentController.java) · [ProviderEarningsController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/payment/controller/ProviderEarningsController.java) · [ProviderPayoutController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/payment/controller/ProviderPayoutController.java) · [RecurringCustomerCheckoutController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/payment/controller/RecurringCustomerCheckoutController.java) · [StripeWebhookController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/payment/controller/StripeWebhookController.java)                                                                                                                                                                                                                                                                   |
| 🗂️ provider               | [ProviderPayoutDetailsController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/provider/controller/ProviderPayoutDetailsController.java) · [ProviderProfileActivityController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/provider/controller/ProviderProfileActivityController.java) · [ProviderProfileController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/provider/controller/ProviderProfileController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                            |
| 🗂️ review                 | [ProviderReviewController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/review/controller/ProviderReviewController.java) · [ReviewController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/review/controller/ReviewController.java) · [ReviewModerationController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/review/controller/ReviewModerationController.java) · [ReviewReportController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/review/controller/ReviewReportController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                       |
| 🗂️ search                 | [ComparisonSummaryController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/search/controller/ComparisonSummaryController.java) · [PublicProviderProfileController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/search/controller/PublicProviderProfileController.java) · [SearchController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/search/controller/SearchController.java) · [SemanticSearchController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/search/controller/SemanticSearchController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                   |
| 🗂️ verification           | [ProviderVerificationController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/verification/controller/ProviderVerificationController.java) · [VerificationAdminController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/verification/controller/VerificationAdminController.java) · [VerificationDocumentController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/verification/controller/VerificationDocumentController.java) · [VerificationReviewQueueController](backend/src/main/java/com/gamagerecruiters/marketplace/modules/verification/controller/VerificationReviewQueueController.java)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                               |

---

<a name="functional-work-packages"></a>

## 🧩 Functional work packages

The following describes functional areas evidenced by the reviewed source, not a blanket claim that every proposed edge case has been accepted.

<a name="wp01--authentication--customer-account"></a>

### 🔑 WP01 — Authentication & customer account

**Owner:** Kalana Dinuja.  
Registration and JWT sessions, email verification/reset, Google sign-in, profile, addresses, favourites, customer payment history.

Integration contribution: Auth/customer API, shared AI gateway, AI-003 & AI-005.

**🔄 Representative workflow:** Register → verify email → authenticate → access authorized account functions.

**🔗 Integration boundary:** Identity and role contracts for all protected modules.

**🎨 Design evidence:** [Phase 03 screen](docs/readme-assets/wp01-login.png) (design submission, not live screenshot).

<a name="wp02--provider-onboarding--verification"></a>

---

### 🪪 WP02 — Provider onboarding & verification

**Owner:** Hiba Jailabdeen.  
Individual/business profiles, verification submission and review, document access, provider profile management.

Integration contribution: Provider and verification services; provider common layout.

**🔄 Representative workflow:** Provider onboarding → submit proof → admin review → verification outcome.

**🔗 Integration boundary:** Provider identity, verification and listing eligibility.

**🎨 Design evidence:** [Phase 03 screen](docs/readme-assets/wp02-verification.png) (design submission, not live screenshot).

---

<a name="wp03--service-listings--catalogue"></a>

### 🛍️ WP03 — Service listings & catalogue

**Owner:** Sahan.  
Category administration, listing creation/editing, pricing, media, publication and public landing.

Integration contribution: Listing/catalog APIs, public/guest common layout.

**🔄 Representative workflow:** Prepare listing → select category and details → manage media → publication workflow.

**🔗 Integration boundary:** Catalogue and listing references used by search and booking.

**🎨 Design evidence:** [Phase 03 screen](docs/readme-assets/wp03-listing-wireframe.png) (design submission, not live screenshot).

---

<a name="wp04--search-discovery--provider-comparison"></a>

### 🔎 WP04 — Search, discovery & provider comparison

**Owner:** Bimsara.  
Keyword and filter search, categories, provider profiles, comparison and AI-assisted discovery.

Integration contribution: Search/discovery, AI-001, AI-002 & AI-006.

**🔄 Representative workflow:** Search and filter → inspect providers → compare relevant options → start booking.

**🔗 Integration boundary:** Discovery and provider selection supplied to booking workflows.

**🎨 Design evidence:** [Phase 03 screen](docs/readme-assets/wp04-search.png) (design submission, not live screenshot).

---

<a name="wp05--booking-scheduling--availability"></a>

### 📅 WP05 — Booking, scheduling & availability

**Owner:** Disura.  
Requests, availability, date/slot selection, reschedules, cancellation, recurring bookings, provider calendar.

Integration contribution: Booking/availability APIs, customer common layout.

**🔄 Representative workflow:** Select listing and availability → request booking → provider response → scheduling lifecycle.

**🔗 Integration boundary:** Booking IDs and status references used by messaging, finance, completion and disputes.

**🎨 Design evidence:** [Phase 03 screen](docs/readme-assets/wp05-booking.png) (design submission, not live screenshot).

---

<a name="wp06--communication-messaging--notifications"></a>

### 💬 WP06 — Communication, messaging & notifications

**Owner:** Danaja Pathmakumara.  
Conversations, attachments, real-time messaging, notifications and email integration.

Integration contribution: WebSocket/STOMP, shared feedback components; dependency and integration QA coordination.

**🔄 Representative workflow:** Establish authorized conversation → send messages → notify recipients → preserve conversation history.

**🔗 Integration boundary:** Communication and notifications support other work packages without owning their business state.

**🎨 Design evidence:** [Phase 03 screen](docs/readme-assets/wp06-messaging.png) (design submission, not live screenshot).

---

<a name="wp07--payments-commission-earnings--payouts"></a>

### 💳 WP07 — Payments, commission, earnings & payouts

**Owner:** Anuruddhika.  
Stripe Checkout, payment records, refund/reconciliation, provider earnings and payout workflows.

Integration contribution: Payment/earnings/finance modules; shared form/basic UI.

**🔄 Representative workflow:** Authorized checkout → external payment event → reconcile application state → finance and earnings handling.

**🔗 Integration boundary:** Payment state supplies booking and provider-finance workflows.

**🎨 Design evidence:** [Phase 03 screen](docs/readme-assets/wp07-checkout.png) (design submission, not live screenshot).

---

<a name="wp08--service-completion-reviews--ratings"></a>

### ⭐ WP08 — Service completion, reviews & ratings

**Owner:** Chathurangi.  
Completion evidence, confirmations, issue/no-show reporting, reviews, rating and moderation integration.

Integration contribution: Completion/review modules and booking lifecycle handoff.

**🔄 Representative workflow:** Complete service → record confirmation or issue → eligible review and rating workflow.

**🔗 Integration boundary:** Completion and review references support booking, earning and dispute workflows.

**🎨 Design evidence:** [Phase 03 screen](docs/readme-assets/wp08-completion.png) (design submission, not live screenshot).

---

<a name="wp09--disputes-administration-moderation--analytics"></a>

### ⚖️ WP09 — Disputes, administration, moderation & analytics

**Owner:** Injas.  
Dispute evidence, decisions/appeals, admin users, moderation, analytics, settings and audit.

Integration contribution: Admin common layout; AI-004 moderation model and integration.

**🔄 Representative workflow:** Submit dispute or report → authorized assessment → resolution/moderation action → audit and analytics.

**🔗 Integration boundary:** Administrative oversight and scoped case handling join evidence across modules.

**🎨 Design evidence:** [Phase 03 screen](docs/readme-assets/wp09-admin.png) (design submission, not live screenshot).

---

<a name="cross-work-package-integration"></a>

## 🔗 Cross-work-package integration

| Workflow boundary                     | What crosses the boundary                                | Engineering responsibility                                                              |
| ------------------------------------- | -------------------------------------------------------- | --------------------------------------------------------------------------------------- |
| 🔑 WP01 → all protected work packages | Authenticated identity and role                          | Enforce access on the server, not only UI navigation                                    |
| 🪪 WP02 / WP03 → WP04                 | Provider verification, catalogue and listing information | Apply visibility and eligibility rules consistently                                     |
| 🔎 WP04 → WP05                        | Selected service/provider context                        | Validate identifiers and availability against server state                              |
| 📅 WP05 ↔ WP06 / WP07                 | Booking context, communication and payment state         | Avoid allowing notifications or browser redirects to become authoritative state changes |
| 💳 WP07 → WP08                        | Authorized financial/booking lifecycle                   | Confirm actual payment state and service eligibility separately                         |
| ⭐ WP08 → WP09                        | Completion, review and issue evidence                    | Preserve ownership and authorization when reporting or investigating                    |
| ⚖️ WP09 → shared administration       | Authorized case, moderation and audit operations         | Respect scoped administrative permissions                                               |

> [!IMPORTANT]
> Logical dependency mapping is not a substitute for method-level API contracts or state-machine validation. Consult the owning controller, service and tests before changing cross-module behaviour.

---

<a name="ai-assisted-capabilities"></a>

## 🤖 AI-assisted capabilities

| ID     | Feature                       | Owner   | Purpose and constraints                                                          |
| ------ | ----------------------------- | ------- | -------------------------------------------------------------------------------- |
| AI-001 | Semantic search               | Bimsara | Natural-language discovery; bounded external calls, conventional search fallback |
| AI-002 | Recommendations               | Bimsara | Assist matching/discovery using marketplace context                              |
| AI-003 | Listing description assistant | Kalana  | Provider-controlled draft generation; user reviews before use                    |
| AI-004 | Message/review moderation     | Injas   | Advisory rule/model risk score; human moderator owns decisions                   |
| AI-005 | Dispute summary assistant     | Kalana  | Neutral summary for authorized admin, not automatic adjudication                 |
| AI-006 | Smart provider ranking        | Bimsara | Optional ranking assistance; feature flag, baseline ranking fallback             |

```mermaid
flowchart TD
  I[Feature request] --> A[Authentication and feature authorization]
  A --> V[Validate and minimize input]
  V --> C{Usable cache where applicable?}
  C -->|Yes| O[Return bounded result]
  C -->|No| L[Quota and concurrency controls]
  L --> G[AI gateway or moderation adapter]
  G -->|Success| O
  G -->|Unavailable or timeout| F[Fallback / explicit unavailable result]
  O --> H[User or moderator reviews]
  F --> H
```

The shared AI architecture includes usage limits, result caching for generation, cooldown on provider throttling, bounded inputs and error mapping, as described in [AI feature docs](docs/ai-features.md). Feature availability depends on configuration and provider access. AI ranking defaults disabled; external CNN model use defaults disabled. Rule-based moderation fallback is distinct from model inference.

AI-004 versioned model: [ai-004-cnn-v1.0.0](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/releases/tag/ai-004-cnn-v1.0.0). Committed CNN-only metrics: 379 evaluation examples, accuracy 89.45%, flag precision 96.08%, recall 81.22%, F1 88.02%, ROC-AUC 95.66%. These are offline model-artifact metrics, not live system or hybrid-app performance. See [model documentation](docs/ai-004/) and [inference service](services/ai-moderation-service/). Model requires versioned artifacts and checksum validation.

---

<a name="run-locally"></a>

## 🚀 Run locally

Install Java 17, Maven, a compatible Node.js runtime (Node 22.22.2 or compatible newer 22.x patch, as required by the locked jsdom 31.0.0), npm and Docker for database-backed integration testing. Use MongoDB 6+; transactional flows need a replica set. Never use shared QA or production databases for destructive testing.

```bash
git clone https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace.git
cd ai-powered-local-services-marketplace
git fetch origin
git switch develop
docker compose up -d mongodb
```

Replace the branch name as appropriate. The compose file provides a **standalone** local MongoDB service; it does not certify transaction-dependent flows. Set up an isolated local replica set or authorized Atlas database for such testing.

Provide server variables via shell, IDE run configuration or trusted dotenv loader; Spring Boot does not automatically load arbitrary .env files. Keep actual values untracked. PowerShell uses $env:VARIABLE = "value".

```bash
cd backend
export MONGODB_URI='mongodb://localhost:27017/marketplace'
export JWT_SECRET='<your local strong secret>'
export CORS_ALLOWED_ORIGINS='http://localhost:5173'
export FRONTEND_BASE_URL='http://localhost:5173'
export WEBSOCKET_ALLOWED_ORIGIN='http://localhost:5173'
mvn spring-boot:run
```

Use actual replica-set URI where needed. Email defaults to development sender, Stripe defaults off, external AI moderation model defaults off. Full registration/payment/model verification requires appropriate integration configuration.

In another terminal:

```bash
cd frontend
npm ci
```

Create frontend/.env.local (untracked):

```dotenv
VITE_API_BASE_URL=http://localhost:8080/api/v1
VITE_SEARCH_FIXTURE_MODE=false
VITE_LISTING_FIXTURE_MODE=false
VITE_DISPUTE_FIXTURE_MODE=false
VITE_USE_COMPLETION_MOCK=false
# Optional:
# VITE_GOOGLE_CLIENT_ID=
# VITE_WS_URL=ws://localhost:8080/ws
```

```bash
npm run dev
```

- Browser: http://localhost:5173
- Backend health: http://localhost:8080/api/health
- REST base: http://localhost:8080/api/v1
- WebSocket: ws://localhost:8080/ws

Health 200 does not prove all integrations. Consult runbooks and use approved synthetic accounts and normal flows.

<a name="configuration-groups"></a>

### ⚙️ Configuration groups

| Area                | Environment variables                                                                                                                                       |
| ------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Data                | MONGODB_URI                                                                                                                                                 |
| Auth                | JWT_SECRET, JWT_ACCESS_TOKEN_EXPIRATION_SECONDS, JWT_REFRESH_TOKEN_EXPIRATION_SECONDS, REQUIRE_EMAIL_VERIFICATION, GOOGLE_CLIENT_ID                         |
| Browser integration | CORS_ALLOWED_ORIGINS, FRONTEND_BASE_URL, WEBSOCKET_ALLOWED_ORIGIN, VITE_API_BASE_URL, optional VITE_WS_URL                                                  |
| Email               | EMAIL_PROVIDER, BREVO_API_KEY, EMAIL_FROM_ADDRESS, EMAIL_FROM_NAME                                                                                          |
| Documents           | CLOUDINARY_CLOUD_NAME, CLOUDINARY_API_KEY, CLOUDINARY_API_SECRET                                                                                            |
| Payments            | STRIPE_ENABLED, STRIPE_SECRET_KEY, STRIPE_WEBHOOK_SECRET, STRIPE_CHECKOUT_SUCCESS_URL, STRIPE_CHECKOUT_CANCEL_URL                                           |
| AI                  | AI_PROVIDER, AI_MODEL, AI_PLATFORM_API_KEY, AI_USER_KEY_ENCRYPTION_SECRET, AI_RANKING_ENABLED, AI_MODERATION_MODEL_ENABLED, AI_MODERATION_MODEL_SERVICE_URL |
| Frontend OAuth      | VITE_GOOGLE_CLIENT_ID (public client ID only)                                                                                                               |

Canonical server keys live in [application.properties](backend/src/main/resources/application.properties) and configuration classes. Current .env.example is not exhaustive; some example expiry names differ from actual bindings. Never put private secrets in VITE\_\* variables.

<a name="test-and-build"></a>

### 🧪 Test and build

```bash
cd backend
mvn clean test
mvn test -Dtest=RefreshConcurrencyIntegrationTest
mvn package
```

Docker is required for concurrency integration test by default. Explicit opt-out -Dskip.docker.tests=true is for constrained local runs, not full QA certification.

```bash
cd frontend
npm ci
npm run lint
npm test
npm run build
```

Run commands from respective directories. See Testing for detailed QA evidence and scope.

---

<a name="github-governance-and-branch-lifecycle"></a>

## 🌿 GitHub governance and branch lifecycle

```mermaid
flowchart LR
  D[develop] -->|Initial QA snapshot| T[Testing]
  T -->|Fresh task branch| F[fix / test / chore]
  F -->|Reviewed PR targeting Testing| T
  T -->|Reviewed integration promotion| D
  D -->|Reviewed stable integration| M[main]
  D -->|Independent deployment baseline| Z[deploy]
```

- **main:** Stable project showcase and final handover baseline, maintained through reviewed integration and approved documentation updates.
- **develop:** Engineering integration baseline containing the reviewed development and QA-integrated implementation, technical references and module integration documentation.
- **Testing:** Dedicated quality assurance, defect correction, verification and historical evidence branch. Retained independently as the reference for QA results, hosted verification and final security assessment outcomes.
- **deploy:** Independent deployment and operations branch containing hosting-specific configuration, Vercel and Render deployment guidance, hosted verification results, operational procedures and deployment handover information.

All four long-lived branches are intentionally retained independently according to their respective purposes. No additional deployment-to-main merge is required for the final project handover.

No direct pushes to protected integration branches. Use descriptive feature/fix/test/docs/chore/refactor branches, conventional commits, scoped PRs, actionable inline review and targeted retests. Squash merge individual approved task PRs according to team workflow. Long-lived promotion requires deliberate integration and tree/ancestry verification; do not independently squash the entire project history. See [CONTRIBUTING.md](CONTRIBUTING.md) (normal develop workflow; QA exception above) and [PR template](.github/pull_request_template.md).

```bash
git fetch origin
git switch Testing
git pull --ff-only origin Testing
git switch -c fix/your-scoped-task
# implement and verify
git add <reviewed-files>
git commit -m "fix(module): describe correction"
git push -u origin fix/your-scoped-task
```

Open PR against designated target, provide tests and baseline SHA, respond to review and wait for TL approval. Coordinate any cross-module changes.

---

<a name="team-409--ownership-and-contributions"></a>

## 👨‍💻 Team 409 — ownership and contributions

**One integrated product, nine distinct work-package contributions.** The following honours the ownership and cross-module collaboration behind the marketplace.

| WP   | Contributor         | Responsibility                                   | Implementation contribution                                                             |
| ---- | ------------------- | ------------------------------------------------ | --------------------------------------------------------------------------------------- |
| WP01 | Kalana Dinuja       | Authentication & customer account                | Auth/customer API, shared AI gateway, AI-003 & AI-005                                   |
| WP02 | Hiba Jailabdeen     | Provider onboarding & verification               | Provider and verification services; provider common layout                              |
| WP03 | Sahan               | Service listings & catalogue                     | Listing/catalog APIs, public/guest common layout                                        |
| WP04 | Bimsara             | Search, discovery & provider comparison          | Search/discovery, AI-001, AI-002 & AI-006                                               |
| WP05 | Disura              | Booking, scheduling & availability               | Booking/availability APIs, customer common layout                                       |
| WP06 | Danaja Pathmakumara | Communication, messaging & notifications         | WebSocket/STOMP, shared feedback components; dependency and integration QA coordination |
| WP07 | Anuruddhika         | Payments, commission, earnings & payouts         | Payment/earnings/finance modules; shared form/basic UI                                  |
| WP08 | Chathurangi         | Service completion, reviews & ratings            | Completion/review modules and booking lifecycle handoff                                 |
| WP09 | Injas               | Disputes, administration, moderation & analytics | Admin common layout; AI-004 moderation model and integration                            |

<a name="team-lead--sithum-buddhika-jayalal"></a>

### 👑 Team Lead — Sithum Buddhika Jayalal

- Project proposal and scope, requirements decomposition, work-package ownership and integration planning.
- Phase assignment/guideline documentation, development baseline, shared repository conventions and GitHub governance.
- Coordination of shared UI/layout ownership and API/data dependencies; team guidance, issue resolution and review checkpoints.
- Protected branch workflow, PR review, regression/correction requests, approval and supervised integration.
- Introduced Testing as an isolated QA integration branch to protect the development baseline; coordinated security/dependency QA, cross-work-package owners and final evidence handover.
- Release planning, documentation consolidation and deployment coordination with Kalana and Bimsara.

Feature implementation credit belongs to the responsible members, including their requirements, design, development and individual QA evidence. Team Lead responsibilities are distinct from individual module implementation. Short names are used where submissions use differing full-name spellings.

---

<a name="complete-sdlc-journey"></a>

## 🗺️ Complete SDLC journey

```mermaid
flowchart LR
  P[Project proposal] --> R[01 Requirements]
  R --> S[02 System design]
  S --> U[03 UI/UX]
  U --> D[04 Development]
  D --> T[05 QA and testing]
  T --> L[06 Deployment and hosted verification]
  T -->|Defect and review| D
  L -->|Verified release feedback| T
```

| Phase                                     | Team outputs                                                                                                                 | How they shaped the implementation                                                                               |
| ----------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------- |
| Project initiation                        | Proposal, roles, scope, business rules and marketplace workflows                                                             | Common goals and role boundaries                                                                                 |
| 01 — Understanding / requirement analysis | Nine individual requirement-analysis submissions; functional and non-functional needs, constraints and dependencies          | Module responsibilities, integration assumptions and acceptance expectations                                     |
| 02 — System design & modelling            | Use-case scenarios, dependencies/integration notes, modelling diagrams and design deliverables                               | Coordinated interfaces, data relationships and service interactions                                              |
| 03 — UI/UX                                | Screen-identification reports, theme/moodboard research, wireframes, high-fidelity screens and design summaries              | Role-based screens, responsive layouts, form states, navigation, confirmation/error states and shared components |
| 04 — Development                          | Java/React source, shared architecture, individual development and AI reports, repository rules and PR iterations            | Nine work packages, six AI feature responsibilities, shared layouts and external-service adapters                |
| 05 — QA & testing                         | Individual QA reports, test cases, functional and integration evidence, defects and retests, dependency/security assessments | Reviewed corrections targeting Testing; qualified evidence from different commits                                |
| 06 — Deployment | Frontend and backend hosting, MongoDB Atlas configuration, external service integration, hosted functional verification and final security assessments | Completed within the hosted demonstration scope; production release clearance is not claimed |

Each phase has a source submission archive. Requirements/design artifacts explain intent; actual code and latest QA evidence establish implementation/verification. Private submissions are held by the project team and are not mirrored wholesale into the public repository.

---

<a name="uiux-design-showcase"></a>

## 🎨 UI/UX design showcase

> [!TIP]
> Click the design images to inspect the original exports at full resolution. Each represents a different work-package design contribution.

Original Phase 03 team design submissions, **not screenshots of the deployed application**. WP03 is a low-fidelity wireframe; remaining examples are high-fidelity. Actual current UI may differ.

|                                                                                                                                                                  |                                                                                                                                           |
| ---------------------------------------------------------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------- |
| **WP01 · Login**<br><img src="docs/readme-assets/wp01-login.png" alt="Login design" width="410">                                                                 | **WP02 · Provider verification**<br><img src="docs/readme-assets/wp02-verification.png" alt="Provider verification design" width="410">   |
| **WP03 · Listing creation (low-fidelity)**<br><img src="docs/readme-assets/wp03-listing-wireframe.png" alt="Listing creation (low-fidelity) design" width="410"> | **WP04 · Search results**<br><img src="docs/readme-assets/wp04-search.png" alt="Search results design" width="410">                       |
| **WP05 · Booking form**<br><img src="docs/readme-assets/wp05-booking.png" alt="Booking form design" width="410">                                                 | **WP06 · Messaging**<br><img src="docs/readme-assets/wp06-messaging.png" alt="Messaging design" width="410">                              |
| **WP07 · Checkout**<br><img src="docs/readme-assets/wp07-checkout.png" alt="Checkout design" width="410">                                                        | **WP08 · Completion confirmation**<br><img src="docs/readme-assets/wp08-completion.png" alt="Completion confirmation design" width="410"> |
| **WP09 · Admin dashboard**<br><img src="docs/readme-assets/wp09-admin.png" alt="Admin dashboard design" width="410">                                             | **Design provenance:** Phase 03 team submissions. See [asset credits](docs/readme-assets/ASSET-CREDITS.md).                               |

---

<a name="quality-and-delivery-status"></a>

## 📊 Quality and delivery status

Nine work-package QA submissions document functional, API, automated, integration and security verification activities across the reviewed engineering baseline.

The final PR #119 integration handover on 21 December 2026 confirmed Stripe Test Mode checkout and webhook processing, Cloudinary document verification and Brevo live email verification within the documented QA scopes. Java startup, MongoDB transactions and WebSocket messaging were also verified within stated isolated test scopes.

Following deployment to Vercel and Render, the planned hosted functional verification activities for all nine work packages were completed between 28 and 31 December 2026.

Key cross-module integration outcomes included:

- Authentication, customer/provider account management and role-based access.
- Provider verification, Cloudinary documents, service catalogue and listing media.
- Live search, provider/service navigation and supported discovery filters.
- Booking, availability, rescheduling and calendar integration.
- WebSocket/STOMP messaging, image attachments and notifications.
- Hosted Stripe Test Mode checkout, successful payment redirection, captured payment, confirmed booking and processed webhook.
- Service completion, reviews, ratings and the verified 48-hour automatic confirmation workflow.
- Dispute workflows, administration and selected resource-ownership and access-control checks.

The final security assessments covered hosted application security, authorization and access control, and backend/frontend dependency vulnerabilities.

Historical test results, including previously documented failures and skipped tests, remain preserved. The final hosted assessment does not represent a newly executed full automated regression suite.

See the [Testing branch](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/Testing) for the detailed QA and hosted verification evidence, and the [deploy branch](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/deploy) for deployment and operational records.

---

<a name="deployment-roadmap"></a>

## 🚀 Deployment roadmap

The reviewed engineering and QA integration baseline supported the successful Phase 06 deployment of FYXO through the independent `deploy` branch.

```mermaid
flowchart LR
  T[Testing reviewed baseline] --> D[develop integration]
  D --> M[main handover baseline]
  D --> Z[deploy branch]
  Z --> V[Vercel frontend]
  Z --> R[Render backend]
  R --> DB[(MongoDB Atlas)]
  V --> Q[Hosted functional verification]
  R --> Q
  Q --> S[Final security assessments]
  S --> H[Project handover]
```

### Hosted integration reference

| Component | Hosted configuration |
| --- | --- |
| Frontend application | [FYXO Marketplace](https://fyxo-marketplace.vercel.app/) |
| Backend service | `https://fyxo-backend.onrender.com` |
| REST API base | `https://fyxo-backend.onrender.com/api/v1` |
| Backend health | `https://fyxo-backend.onrender.com/api/health` |
| WebSocket/STOMP | `wss://fyxo-backend.onrender.com/ws` |
| Database | MongoDB Atlas |
| Media and documents | Cloudinary |
| Transactional email | Brevo |
| Payment environment | Stripe Test Mode |

The planned hosted functional verification activities for WP01–WP09 and the final scoped security assessments were completed by 31 December 2026.

Hosting-specific environment configuration, deployment procedures and operational requirements are maintained in the dedicated [deploy branch](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/deploy).

The `develop` branch remains the engineering integration reference. Deployment-specific configuration is maintained independently, and no additional cross-branch integration is required for the documentation handover.

The hosted environment represents a verified project demonstration within its documented scope, not unrestricted commercial production operation.

---

<a name="security-and-release-boundaries"></a>

## 🔐 Security and release boundaries

The engineering baseline incorporates server-side authorization, role-based access control, resource ownership validation, token lifecycle management, input validation, rate limiting, restricted document access and signed payment webhook verification.

The final security assessments completed on 28–29 December 2026 included:

- Passive hosted application security assessment using OWASP ZAP.
- Hosted authorization and access-control verification using approved test accounts.
- Backend dependency vulnerability assessment using OWASP Dependency-Check.
- Frontend dependency vulnerability assessment using npm audit.

All six selected authorization and access-control test groups passed. The passive hosted assessment reported no High-severity ZAP findings within its tested scope.

The final dependency assessment reported 22 remaining backend CVEs and seven frontend findings. Their applicability, practical risks and recommended upgrades were evaluated and documented.

Remaining engineering hardening recommendations include frontend security headers, refresh-token storage improvements, dependency upgrades and further review of the login response-timing concern identified in QA but not retested in the hosted environment.

These recommendations are retained for future engineering maintenance and are not represented as implemented or fully remediated.

Use authorized test data, securely managed environment variables and approved integration credentials. Never commit private credentials, authentication tokens, sensitive verification evidence or database backups.

Detailed security findings, historical QA results and verification limitations are maintained in the [Testing branch](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/Testing), with hosting-specific requirements maintained in the [deploy branch](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/deploy).

The completed assessments do not constitute exhaustive security certification or unrestricted production release clearance. See [SECURITY.md](SECURITY.md).

---

<a name="documentation--acknowledgements"></a>

## 📚 Documentation & acknowledgements

- [Contribution guidelines](CONTRIBUTING.md) · [security policy](SECURITY.md)
- [Authentication frontend](docs/auth-frontend.md) · [Google sign-in](docs/google-sign-in.md) · [email verification and reset](docs/email-verification-password-reset.md)
- [Customer favourites](docs/customer-favourites.md) · [customer profile and payments](docs/customer-profile-and-payments.md)
- [Rate limiting](docs/rate-limiting.md) · [AI architecture](docs/ai-features.md) · [AI-004 model](docs/ai-004/)
- [Payment redirect security](backend/WP07-CHECKOUT-REDIRECT-SECURITY.md) · [checkout recovery](backend/WP07-CHECKOUT-RECOVERY.md) · [refund recovery](backend/WP07-REFUND-RECOVERY.md) · [payout policy](backend/WP07-PAYOUT-POLICY.md) · [financial jobs runbook](docs/wp07-financial-jobs-runbook.md)
- [Testing source baseline](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/tree/0d5d38da09e0c45fb04b3b53d7446b57ae617099) · [Integration and dependency QA PR #119](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/pull/119)
- [Design asset credits](docs/readme-assets/ASSET-CREDITS.md)

Developed by Gamage Recruiters Software Engineering Team 409. Thank you to each contributor for requirements, modelling, design, implementation, testing, review and integration work. No open-source license is implied; follow repository and organization permissions.

---

<a name="final-handover-statement"></a>

## 🏁 Final handover statement

The FYXO engineering integration baseline represents the collaborative development, cross-module integration, technical review and quality assurance activities completed by Gamage Recruiters Software Engineering Team 409.

As of 31 December 2026, the reviewed development and QA baselines have been integrated, the hosted deployment has been completed through the independent `deploy` branch, and all nine work packages have completed their planned hosted functional verification scopes.

The `develop` branch remains the technical reference for future development, maintenance, module integration and engineering handover. Historical QA evidence is preserved in `Testing`, while hosting configuration and operational procedures are maintained independently in `deploy`.

Known limitations, security hardening recommendations and operational follow-up activities are documented for future maintainers.

<div align="center">

**💙 Built through collaboration · Gamage Recruiters Software Engineering Team 409**

[⬆️ Back to navigation](#contents)

</div>
