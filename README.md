# NexusHR — Modules 1 & 2: Foundation, Auth, Employee & Org Management

Enterprise Employee Management & Project Collaboration Platform. This drop covers **Modules 1-2 of 7** — see the design document for the full roadmap.

## What's in this drop

**Module 1 — Foundation & Auth**
- JWT auth (access + rotating refresh tokens, hashed at rest)
- Google OAuth2 login, provisioning new users on first sign-in
- Email verification and password reset flows (via MailHog in dev)
- Account lockout after 5 failed attempts
- Role-based access control (`ADMIN`, `HR`, `MANAGER`, `EMPLOYEE`) seeded via Flyway
- Global exception handling with a consistent error envelope
- Rate limiting on `/login`, `/register`, `/forgot-password`
- OpenAPI/Swagger docs

**Module 2 — Employee & Org Management**
- Department CRUD (Admin/HR), blocked from deleting a department that still has active employees
- Employee CRUD: Admin/HR-initiated creation, self-service + admin profile updates (PATCH semantics)
- Search/filter/paginate employees by name, email, department, status (JPA Specifications)
- Employee status lifecycle (`ACTIVE` / `SUSPENDED` / `DEACTIVATED`) + soft delete
- Avatar upload to S3 (validated: JPEG/PNG/WebP, 5MB max), served via time-limited pre-signed URLs
- Audit logging on every mutation (`AuditService`, written async on its own transaction so it never blocks or breaks the operation it's describing) with an Admin-only paginated viewer

Dockerized stack: Postgres, Redis, MailHog, backend.

## Running locally

```bash
cp .env.example .env      # fill in JWT_SECRET at minimum; AWS_* only needed for avatar upload
docker compose up --build
```

- API: `http://localhost:8080`
- Swagger UI: `http://localhost:8080/swagger-ui.html`
- MailHog (view verification/reset emails): `http://localhost:8025`

## Running tests

```bash
cd backend
mvn clean verify
```

## Honest status notes (read before assuming this is "done")

1. **Test coverage**: `AuthServiceImplTest`, `EmployeeServiceImplTest`, and `DepartmentServiceImplTest` cover the service-layer branches for both modules. Controllers, security config, and the S3/OAuth2 integration paths do **not** yet have integration tests. The pom's Jacoco gate is set to 90% bundle-wide; as committed, this will **not** clear that gate yet — that's the next thing to add, not a rounding error to ignore.
2. **`mvnw` wrapper**: not included (needs network access to generate the wrapper jar, which this environment doesn't have). The Dockerfile builds with the `maven:3.9.9-eclipse-temurin-21-alpine` image instead.
3. **Unverified compile**: written to compile cleanly against Spring Boot 3.3.4 / Java 21, but this sandbox has no network access to actually run `mvn compile` against Maven Central. Run `mvn clean verify` locally as your first step — if anything doesn't compile, bring the error back and I'll fix it immediately.
4. **S3 credentials required at boot**: `S3Config` builds an `S3Client` bean eagerly. If you don't plan to test avatar upload yet, any placeholder values in `.env` (even fake ones) are enough to let the app start — it only fails on an actual upload call, not at startup.
5. **Frontend**: not included in this drop — only design mockups (login screen, admin employee directory, employee self-service dashboard) delivered inline in chat so far.

## Next

Confirm this drop looks right (or send back compiler/test failures), and I'll move to **Module 3: Attendance & Leave**.
