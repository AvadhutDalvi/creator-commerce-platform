
# Creator Commerce Platform

Creator Commerce Platform (InfluenceBridge) connects businesses and content creators. Verified businesses publish campaigns directly. Eligible creators can browse and search published campaigns through the Spring Boot backend.

## Overview

Creator Commerce Platform aims to simplify influencer marketing by providing a centralized platform where businesses can find suitable creators and creators can discover relevant brand collaboration opportunities.

The platform focuses on structured campaign management, transparent negotiations, secure authentication, and reliable collaboration workflows.

## MVP scope

The backend supports registration, JWT authentication, role-based access, creator and business profiles, shared categories and YouTube connections. Business Verification through B7.3 includes manual administrator approval or rejection. YouTube is the only enabled MVP social provider. Instagram activation is deferred and platform fees remain inactive.

Business owners can [create and manage drafts and publish campaigns](docs/api/campaigns.md). C1 and C1-R1 cover draft management and owner reads. C2 lets eligible owners with approved Business Verification publish directly from `DRAFT` to `PUBLISHED`. Individual campaigns do not require approval.

Active creators with a profile can [browse published campaigns and retrieve details](docs/api/campaigns.md#creator-campaign-discovery). They can filter by category and search titles without creator verification or a connected social account. Discovery checks the owning business on every request and includes the full campaign budget.

**Future work** includes frontend integration, portfolios, campaign applications, creator selection, negotiations, collaboration, deliverables, reviews and payments.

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

The Spring Boot backend is a modular monolith.

- Frontend: planned React-based user interface
- Backend: Spring Boot REST API
- Database: PostgreSQL
- External integrations: YouTube OAuth, private verification document storage and a planned payment gateway

## Repository Structure

```text
creator-commerce-platform/
├── frontend/ (planned)
├── backend/
├── docs/
│   ├── architecture/
│   ├── database/
│   ├── product-workflow/
│   └── api/
├── .github/
├── .gitignore
├── README.md
└── CONTRIBUTING.md
```

## Development Status

| Campaign milestone | Status |
| --- | --- |
| C1 — Campaign Foundation and Draft Management | Accepted and merged into `develop` through PR #9 |
| C1-R1 — Security and Consistency Hardening | Accepted and merged with C1 |
| C2 — Direct Campaign Publication | Accepted and merged into `develop` through PR #10 |
| C3 — Creator Campaign Discovery | Formally accepted for MVP backend development. Owner-controlled Git verification and integration are pending. |
| C4 — Campaign Applications and Applicant Management | Proposed, not started |
| Creator selection and negotiation, collaboration and deliverables, payments | Future scope |

The owner accepted the C3 independent review verdict of **PASS WITH CONCERNS**. No mandatory production remediation was identified. Documentation alignment is complete and awaits owner approval. See [development status](docs/development-status.md#campaigns-and-roadmap) for integration history, verification and finding dispositions. Staging and production deployment require separate approval.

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
