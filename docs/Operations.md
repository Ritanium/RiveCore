# Operator guide

## Storage

The default SQLite database uses one pooled connection. Store it on local disk. For a network use a dedicated empty database, a scoped account, and a unique server name per Paper instance. Put the JDBC URL in RIVE_JDBC_URL and credentials in RIVE_DB_USER and RIVE_DB_PASSWORD in the process environment. Use verified TLS for remote SQL. Example URL forms follow.

- `jdbc:postgresql://db.example.org/rive?sslmode=verify-full`
- `jdbc:mysql://db.example.org/rive?sslMode=VERIFY_IDENTITY`
- `jdbc:mariadb://db.example.org/rive?sslMode=verify-full`

Stop all writers and take a backup before upgrading. With SQLite copy the closed database and its sidecars. Use pg_dump with pg_restore, mariadb-dump with mariadb, or mysqldump with mysql for remote storage. Restore into an empty database and verify counts plus a test user's history before switching over. Run schema creation on one instance first. MySQL-family DDL can implicitly commit. In case of a failed upgrade restore the backup and previous JAR together before retrying. Never edit schema_versions to bypass a failed migration.

## Troubleshooting

If the ready line does not appear, leave the server private and inspect YAML versions, database permissions, disk space and pool errors. An unavailable backend locks new logins. Do not use Bukkit reload. Native library access warnings from SQLite on Java 25 are distinct from failed tests. Do not grant native access indiscriminately.

## Test client

Only for an isolated disposable local instance. Use Paper 26.4.1 build 93 with a separately accepted Minecraft EULA, server-ip=127.0.0.1, server-port=25584, online-mode=false, enforce-secure-profile=false and network-compression-threshold=-1. Never expose that setup externally. Run `node tests/client.mjs RiveTest "rivecore version"` after startup and adding RiveTest to the local whitelist. The test client does a protocol 779 handshake, accepts configuration and stays connected briefly. Check the server log and console profile lookup. No client libraries or game assets ship in the plugin.
