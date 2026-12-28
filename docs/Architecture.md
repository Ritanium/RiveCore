# Architecture and roadmap

The phases in [the work log](../PROGRESS.md) follow §33 of [the brief](../SPEC.md). Each checkpoint runs Gradle and records test scope and remaining work. Release gates include connected client tests, provider concurrency tests, a permission review, failure injection, restore rehearsal and profiling.

* rive-api owns immutable records and public service contracts. Identity is always a UUID. Display names are never authority.
* rive-common contains platform-independent policies. Time is an input for expiration. Platform adapters pass values into services and dispatch UI changes on the server thread.
* rive-storage owns Hikari, schema changes, transactions and bounded background execution. The authoritative database is shared for network installations. Notifications invalidate snapshots. They never carry arbitrary console input.
* rive-paper composes services and registers commands on the Paper lifecycle. A failed storage dependency must deny new logins. Administrative nodes require explicit grants. The console bootstraps access.
* rive-velocity and rive-web are separate processes. The standalone server cannot depend on either being reachable.

## Public references

[Paper setup](https://docs.papermc.io/paper/dev/project-setup/) and [Brigadier lifecycle](https://docs.papermc.io/paper/dev/command-api/basics/registration/) informed registration. The pinned [POM](https://repo.papermc.io/repository/maven-public/io/papermc/paper/paper-api/26.4.1.build.93-beta/paper-api-26.4.1.build.93-beta.pom) and [server manifest](https://fill.papermc.io/v3/projects/paper/versions/26.4.1/builds/93) are the version authorities.

Reviewed [LuckPerms context concepts](https://github.com/LuckPerms/wiki/blob/master/pages/Context.md) and [API guidance](https://github.com/LuckPerms/wiki/blob/master/pages/Developer-API-Usage.md) for scoped membership and offline lookup, [EssentialsX features](https://www.essentialsx.net/wiki/introduction) and [API](https://jd-v2.essentialsx.net/) for utilities and integration boundaries, and the public [Phoenix feature description](https://refinedev.org/product/phoenix) for grant and staff workflows. No third-party plugin code or private Phoenix API is required.
