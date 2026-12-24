
# Creator Commerce Platform

Creator Commerce Platform (InfluenceBridge) is a marketplace in development for businesses and content creators. Its Spring Boot backend supports campaign drafts and direct publication by verified businesses.

## Overview

Creator Commerce Platform aims to simplify influencer marketing by providing a centralized platform where businesses can find suitable creators and creators can discover relevant brand collaboration opportunities.

The platform focuses on structured campaign management, transparent negotiations, secure authentication, and reliable collaboration workflows.

## MVP scope

The backend supports registration, JWT authentication, role-based access, creator and business profiles, and YouTube connections. Business Verification through B7.3 includes manual administrator approval or rejection.

Business owners can [create and manage drafts and publish campaigns](docs/api/campaigns.md). C1 and C1-R1 cover draft management and owner reads. C2 lets eligible owners with approved Business Verification publish directly from `DRAFT` to `PUBLISHED`. Individual campaigns do not require approval.

**Future work** includes creator portfolios, campaign discovery and applications, selection, offers and counteroffers, collaboration confirmation, budget commitments, Razorpay test-mode payments, deliverable submission and revision, reviews and ratings. Frontend integration is incomplete.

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

The owner accepted C1, C1-R1 and C2 for MVP backend development. The independent C2 review returned **PASS WITH CONCERNS**. The owner deferred all eight findings. C2 documentation review and owner-controlled Git integration are pending. C3 has not started. See [development status](docs/development-status.md) for implemented features, verification evidence and the roadmap. Staging and production deployment require separate approval.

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
