
# Creator Commerce Platform

Creator Commerce Platform (InfluenceBridge) connects businesses and content creators. Its Spring Boot backend supports the marketplace workflow from business verification to agreement on collaboration terms.

## Overview

Administrators verify businesses. Eligible owners publish campaigns directly and review applicants. Creators discover campaigns and apply. An owner can then propose terms to an applicant. Both participants must agree to the same offer version before the backend confirms the collaboration and accepts the application.

## MVP scope

The backend supports registration, JWT authentication, role-based access, creator and business profiles, shared categories and YouTube connections. Business Verification through B7.3 includes manual administrator approval or rejection. YouTube is the only enabled MVP social provider. Instagram activation is deferred and platform fees remain inactive.

Business owners can [create and manage drafts and publish campaigns](docs/api/campaigns.md). C1 and C1-R1 cover draft management and owner reads. C2 lets eligible owners with approved Business Verification publish directly from `DRAFT` to `PUBLISHED`. Individual campaigns do not require approval.

Active creators with a profile can [browse published campaigns and retrieve details](docs/api/campaigns.md#creator-campaign-discovery). They can filter by category and search titles without creator verification or a connected social account. Discovery checks the owning business on every request and includes the full campaign budget.

**Campaign applications (C4 and C4-R1).** Creators can [apply once per eligible campaign](docs/api/campaigns.md#campaign-applications) with an optional plain-text message. The backend validates strict UTF-8 and records a pending application without compensation or a reserved slot. Creator history and business applicant lists and details remain read-only, including after campaign expiry.

**[Structured negotiation](docs/api/campaigns.md#structured-negotiation) (C5).** Each offer records compensation in INR paise, deliverable descriptions, a revision limit and an optional note. Counteroffers preserve earlier versions. Confirmation checks the total committed budget and creator limit atomically. Applications and open offers reserve neither.

**Future work** includes frontend integration, portfolios, shortlisting, automated ranking, chat, notifications, collaboration execution, deliverable submissions and revisions, reviews, payments, escrow and settlement.

## Technology Stack

### Backend
- Java
- Spring Boot
- Spring Security
- Spring Data JPA / Hibernate
- PostgreSQL
- Flyway

### Frontend (planned)
- React
- TypeScript
- Vite
- Tailwind CSS

### Tools and Integrations
- Git and GitHub
- Docker
- YouTube OAuth
- Razorpay (planned test-mode integration)
- JUnit and Testcontainers

See [project context](PROJECT_CONTEXT.md) for backend versions and development boundaries.

## Project Architecture

The Spring Boot backend is a modular monolith. Campaign services use JPA for drafts and publication and parameterized JDBC for discovery, applications and negotiations. Flyway migrations span V1–V18. See the [database design](docs/database/database-design.md#8-module-4--collaborations-and-negotiations) for transaction and audit rules.

- Frontend: planned React-based user interface
- Backend: Spring Boot REST API
- Database: PostgreSQL
- External integrations: YouTube OAuth, private verification document storage and a planned payment gateway

## Repository Structure

```text
creator-commerce-platform/
├── frontend/ (planned)
├── backend/ (src/main and src/test)
├── docs/
│   ├── architecture/
│   ├── database/
│   ├── development-status.md
│   └── api/
├── .github/
├── .gitignore
├── PROJECT_CONTEXT.md
├── README.md
└── CONTRIBUTING.md
```

## Development Status

| Campaign milestone | Status |
| --- | --- |
| C1 — Campaign Foundation and Draft Management | Accepted and merged into `develop` through PR #9 |
| C1-R1 — Security and Consistency Hardening | Accepted and merged with C1 |
| C2 — Direct Campaign Publication | Accepted and merged into `develop` through PR #10 |
| C3 — Creator Campaign Discovery | Accepted and merged into `develop` through PR #11 |
| C4 — Campaign Applications and Applicant Management | Formally accepted for MVP backend development. Applicant access is read-only. |
| C4-R1 — Strict UTF-8 Request Validation | Formally accepted after independent PASS. C4-01 closed. |
| C5 — Structured negotiation and collaboration confirmation | Formally accepted with C5-R1 and C5-R2 on 2 January 2027 after independent PASS WITH CONCERNS |
| Execution and payments | Future scope |

The [accepted C5 verification record](docs/development-status.md#accepted-c5-verification) covers 796 backend cases. Of these, 785 passed, including all 322 campaign cases, with zero failures, zero errors and 11 existing Instagram skips. C4 is merged. C5 documentation awaits owner approval and Git integration remains owner-controlled and pending. C6 is unstarted and unauthorized. B6.1 live Cloudinary verification remains incomplete. Staging and production readiness remain unverified.

## Development Workflow

The owner controls all Git operations. The following is the project workflow for authorized changes.

1. Create a feature branch from `develop`.
2. Implement the assigned feature.
3. Test the changes.
4. Commit using Conventional Commit messages.
5. Open a Pull Request into `develop`.
6. Merge tested and reviewed changes.
7. Merge stable releases into `main`.

## Documentation

Project documentation will be maintained in the `docs/` directory.

- Product workflow
- Technical architecture
- Database design
- API documentation

## Future Enhancements

- AI-powered creator and campaign matching
- Additional social integrations beyond YouTube (Instagram deferred)
- Campaign analytics
- Automated notifications
- Advanced payment and payout workflows

## License

License to be determined before public release.
