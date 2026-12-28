# PostgreSQL 17 with the pgvector extension
FROM pgvector/pgvector:pg17
ENV POSTGRES_DB=acms_db
# *.sql and *.sh files run in name order, only when the data volume is empty
COPY init/ /docker-entrypoint-initdb.d/
