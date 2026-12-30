# Run ACMS on another laptop

For a Windows laptop with 16 GB of memory and about 20 GB of free disk space. The first start needs the internet. After that the app works offline.

## 1. Install

- **Docker Desktop:** https://www.docker.com/products/docker-desktop. Start it and wait until it says it is running.
- **Ollama:** https://ollama.com/download. Then run these in PowerShell:

```powershell
ollama pull qwen3:1.7b
ollama pull qwen3-embedding:0.6b
```

Java, Maven and PostgreSQL are not needed. Docker brings them.

## 2. Copy from the old laptop

Use a USB stick, not email or a public website: the backup holds case data and passwords in protected form.

| Copy | Why |
|---|---|
| The project folder | The app. Leave out `target` if it is there |
| `db/backup/acms.dump` | All cases, users and documents. Make a new one first: see "Back up and restore" in `README.md` |
| `db/backup/evidence` | The evidence files |

`.env` is in the project folder. Keep it private. Without it, copy `.env.example` to `.env` and set its three passwords.

## 3. Start

In PowerShell, in the project folder:

```powershell
docker compose up -d --build
```

Docker downloads these images by itself, so there is no need to search for them:

| Image | Used for |
|---|---|
| `pgvector/pgvector:pg17` | The database |
| `maven:3.9-eclipse-temurin-21` | Builds the app. May be deleted afterwards |
| `eclipse-temurin:21-jre` | Runs the app |

Open http://localhost:8080. The new laptop now has the original sample cases, but nobody can sign in yet.

## 4. Bring your own data

**This replaces everything in the database of the new laptop. Never run it on the old one.**

```powershell
docker compose stop app
docker compose cp db/backup/acms.dump db:/tmp/acms.dump
docker compose exec db dropdb -U postgres acms_db
docker compose exec db createdb -U postgres acms_db
docker compose exec db psql -q -U postgres -d acms_db -f /docker-entrypoint-initdb.d/05-roles.sql
docker compose exec db pg_restore -U postgres -d acms_db --exit-on-error /tmp/acms.dump
docker compose exec db psql -q -U postgres -d acms_db -f /docker-entrypoint-initdb.d/05-roles.sql
docker compose up -d
docker compose cp db/backup/evidence/. app:/data/evidence
docker compose exec -u root app chown -R 10001 /data/evidence
```

Sign in with the same user names and passwords as before.

## 5. Check

- Cases shows the same number as on the old laptop.
- An evidence item says "unchanged" after **Verify**.
- AI search answers a question. If it says the AI service is not available, start Ollama.

If the page does not open, look at `docker compose ps` and `docker compose logs app`.

Stop with `docker compose down`. Never add `-v`: it deletes the database.
