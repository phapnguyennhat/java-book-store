---
name: integration-testing
description: Use when running tests, writing integration tests, or checking a feature end to end (curl, browser, Swagger) in this project - anything that creates users, shops, books or other data. Keeps test data out of the local dev database.
---

# Integration and e2e testing

**Never create data in the dev stack** (app on 8080, Postgres `bookstore`). It holds the user's own accounts and demo data. Use the test stack: same `docker-compose.yml`, settings from `.env.test`, its own containers, ports and volume.

## Run

```sh
docker compose --env-file .env.test up -d --wait   # start the test stack
./mvnw verify                                      # integration tests use it automatically
./mvnw spring-boot:test-run                        # e2e: app on http://localhost:8081
docker compose --env-file .env.test down -v        # stop and wipe
```

Always run from the project root.

## e2e

- Send requests to **8081** only. `./mvnw spring-boot:run` and port 8080 are the dev app.
- SQL: `docker compose --env-file .env.test exec postgres psql -U bookstore -d bookstore_test`
- Emails: http://localhost:58025
- Do not run `scripts/seed.py`: it reads `.env`, so it writes to dev.

## Writing tests

- `@SpringBootTest` as in the existing tests; no profile or property needed.
- The database may hold rows from earlier runs: use random emails/slugs (`UUID.randomUUID()`).
- A new setting goes in `.env`, `.env.example` **and** `.env.test`, or tests fall back to the dev value.
