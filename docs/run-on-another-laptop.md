# Run ACMS on another laptop

For a Windows laptop with 16 GB of memory and about 20 GB of free disk space. The first start needs the internet. After that the app works offline.

## 1. Install

| Program | Address |
|---|---|
| Git | https://git-scm.com/downloads |
| Docker Desktop. Start it, and wait until it says it is running | https://www.docker.com/products/docker-desktop |
| Ollama, for the AI | https://ollama.com/download |

Java, Maven, PostgreSQL and pgvector are not needed. The Docker images have them.

## 2. Get everything

In PowerShell:

```powershell
git clone https://github.com/Akshitha-73/acb_demo.git
cd acb_demo

docker pull akshith73/acms-db-data:3
docker pull akshith73/acms-app:3
docker tag akshith73/acms-db-data:3 acms-db:latest
docker tag akshith73/acms-app:3 acms-app:latest

ollama pull qwen3:1.7b
ollama pull qwen3-embedding:0.6b
```

| Image | What is in it |
|---|---|
| `acms-db-data:3` | PostgreSQL 17 with pgvector, and the demo data: users, 121 cases, documents and the AI search index |
| `acms-app:3` | The app, version demo-v19 |

## 3. Settings

```powershell
Copy-Item .env.example .env
notepad .env
```

Choose three passwords for the database: `DB_PASSWORD`, `DB_OWNER_PASSWORD` and `DB_APP_PASSWORD`. Use letters and numbers. They can be different from the ones on the old laptop.
For the demo also add these lines, without a `#` in front:

```
DEMO_MODE=true
PASSWORD_MIN_LENGTH=6
```

## 4. Start

```powershell
docker compose up -d --no-build
docker compose ps
```

Use `--no-build` the first time. With `--build` the database would have only the old sample cases. Open http://localhost:8080 and sign in with the same usernames and passwords as on the old laptop.

## 5. Evidence files

The files of evidence are not in the images. Copy the folder `db/backup/evidence-before-six-pieces` from the old laptop with a USB stick into `db/backup`. Then:

```powershell
docker compose cp db/backup/evidence-before-six-pieces/. app:/data/evidence
docker compose exec -u root app chown -R 10001 /data/evidence
```

Without them everything works, except opening those files.

## 6. Check

- Cases shows 121 for the DG.
- AI search answers "What did the laboratory find in DEMO-003?". If it says that the AI is not available, start Ollama.

| Problem | What to do |
|---|---|
| The page does not open | `docker compose ps`, then `docker compose logs app --tail 50` |
| Port 8080 or 5433 is in use | Stop the other program that uses it |
| "DB_PASSWORD is missing" | Step 3 was left out |
| Old cases, or nobody can sign in | The laptop already had an ACMS database. See the next part |

## Every day

| To do this | Command |
|---|---|
| Start | `docker compose up -d --no-build` |
| Stop | `docker compose down` |
| Get a newer app | `git pull`, then `docker compose up -d --build`. The database keeps its data |

**Never add `-v` to `docker compose down`.** It deletes the database and the evidence files.

## A laptop that already has an ACMS database

The database image loads its data only into a new, empty volume. An older database stays as it is: the app updates its tables and keeps its cases.
To take over the data of another laptop, make a backup of both first. **The next commands replace everything in the database of this laptop. Never run them on the old one.**

```powershell
docker compose stop app
docker compose cp db/backup/acms.dump db:/tmp/acms.dump
docker compose exec db dropdb -U postgres acms_db
docker compose exec db createdb -U postgres acms_db
docker compose exec db psql -q -U postgres -d acms_db -f /docker-entrypoint-initdb.d/05-roles.sql
docker compose exec db pg_restore -U postgres -d acms_db --exit-on-error /tmp/acms.dump
docker compose exec db psql -q -U postgres -d acms_db -f /docker-entrypoint-initdb.d/05-roles.sql
docker compose up -d --no-build
```

How to make `acms.dump` is in `README.md`, under "Back up and restore".
