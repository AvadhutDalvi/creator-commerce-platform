
# Creator Commerce Platform

A full-stack marketplace that connects content creators and businesses, enabling them to discover collaboration opportunities, manage marketing campaigns, negotiate partnerships, and track their collaborations.

## Overview

Creator Commerce Platform aims to simplify influencer marketing by providing a centralized platform where businesses can find suitable creators and creators can discover relevant brand collaboration opportunities.

The platform focuses on structured campaign management, transparent negotiations, secure authentication, and reliable collaboration workflows.

## Planned MVP scope

- User registration and authentication
- Role-based access for creators, businesses, and administrators
- Creator profiles and portfolios
- Business profiles and verification
- [Campaign creation and draft management](docs/api/campaigns.md) (owner backend accepted)
- Creator campaign discovery and applications
- Offer and counteroffer negotiation
- Collaboration confirmation and budget enforcement
- Razorpay test-mode payment integration
- Deliverable submission and revision workflow
- Reviews and ratings

## Technology Stack

### Backend
- Java
- Spring Boot
- Spring Security
- Spring Data JPA / Hibernate
- PostgreSQL
- Flyway

### Frontend
- React
- TypeScript
- Vite
- Tailwind CSS

### Tools and Integrations
- Git and GitHub
- Docker
- Razorpay (Test Mode)
- JUnit and Testcontainers

> Technology versions and dependencies will be finalized during project setup.

## Project Architecture

The application will follow a modular monolithic architecture.

- Frontend: React-based user interface
- Backend: Spring Boot REST API
- Database: PostgreSQL
- External integrations: Payment gateway and future third-party services

## Repository Structure

```text
creator-commerce-platform/
├── frontend/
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

The owner accepted C1 campaign drafts and C1-R1 hardening for MVP backend development. Campaign publication, creator applications and frontend integration remain pending. See [development status](docs/development-status.md) for implemented features, verification evidence and the roadmap. Staging and production deployment require separate approval.

## Development Workflow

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
- Social media account integrations
- Campaign analytics
- Automated notifications
- Advanced payment and payout workflows

## License

License to be determined before public release.
