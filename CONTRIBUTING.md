
# Contributing Guidelines

Thank you for contributing to the Creator Commerce Platform.

These guidelines help maintain code quality, consistency, and a professional development workflow.

## 1. Branching Strategy

We follow a structured Git branching strategy.

- `main`: Stable and release-ready code.
- `develop`: Integration branch for ongoing development.
- `feature/*`: New feature development.
- `fix/*`: Bug fixes.
- `docs/*`: Documentation updates.

Feature branches should be created from `develop`.

## 2. Development Workflow

1. Pull the latest changes from `develop`.
2. Create a dedicated branch for your task.
3. Implement the required changes.
4. Test your implementation.
5. Commit using Conventional Commits.
6. Create a Pull Request targeting `develop`.
7. Review and merge after validation.

## 3. Commit Message Convention

Use the following format:

`type: short description`

Examples:

- `feat: add creator registration`
- `fix: resolve authentication issue`
- `docs: update project documentation`
- `test: add campaign service tests`
- `refactor: simplify profile service`
- `chore: configure project dependencies`

## 4. Code Quality

- Follow established project coding conventions.
- Write readable and maintainable code.
- Avoid unnecessary duplication.
- Add appropriate validation and error handling.
- Write tests for important business logic.
- Update documentation when necessary.

## 5. Security Guidelines

- Never commit passwords, API keys, or access tokens.
- Store sensitive configuration in environment variables.
- Validate and sanitize user inputs.
- Follow secure authentication and authorization practices.

## 6. Pull Request Guidelines

Every Pull Request should:

- Have a clear title and description.
- Explain the changes made.
- Reference related issues when applicable.
- Include testing details.
- Avoid unrelated changes.

## 7. General Guidelines

Keep changes focused, reviewable, and aligned with the approved MVP scope.

When a requirement or technical decision needs to change, discuss it before introducing significant architectural changes.
