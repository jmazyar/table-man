# TableLane

A first-stage restaurant ordering application. Restaurant owners create an account, configure tables, build a menu, print a QR code for each table and manage incoming orders. Guests scan a table QR code, view the menu and submit an order.

## Run locally

Install Docker and Docker Compose. From this directory run:

```sh
docker compose up --build
```

Open http://localhost:8080. Register an account, add menu items and print table codes. PostgreSQL data is stored in `workspace/postgres` inside the project folder. This directory is excluded from Git. Menu photos are stored in PostgreSQL alongside menu items, so they are included in database backups. To stop the app, run `docker compose down`.

Each restaurant has a shareable menu link in the dashboard. Table QR codes open the menu with the table preselected. The restaurant page offers a camera scanner, which requires HTTPS or localhost and camera permission. Guests can submit reservation requests from that page. Owners review requests in the dashboard and contact guests to confirm or decline them. Phone cameras can also scan the codes directly. QR codes and restaurant links use the address in the owner's browser. To scan from another device, open the dashboard using a hostname reachable by that device. HTTPS and a publicly reachable hostname are required for an internet deployment. Owners can choose the restaurant currency.

## Configuration

Set `DB_PASSWORD` and a `JWT_SECRET` of at least 32 UTF-8 bytes in a local `.env` file before deploying. The defaults in Compose are for local development only. Set `PORT` to change the exposed port. Use a PostgreSQL-aware backup such as `pg_dump` before migration or upgrades. The `workspace/postgres` directory contains the live database and is managed by the container.

## Current scope

The application contains a React web frontend, a Java Spring Boot REST API and PostgreSQL containers. The API accepts `JDBC_DATABASE_URL`, `DB_USER`, `DB_PASSWORD` and `JWT_SECRET`, allowing the same container to connect to a managed PostgreSQL database. AWS ECS Fargate and RDS are future deployment targets and are not provisioned by this project. Its responsive web interface works in modern Android and iPhone browsers. Native apps, automated reservation availability and notifications, payment processing, account recovery, production security hardening and independently deployable business microservices are future work. Guest orders are anonymous and table QR links are reusable. Run behind HTTPS and add authentication safeguards before exposing it publicly.

## Project structure

- `web/src` contains the React application and styles. Nginx serves the built frontend and proxies API requests.
- `api/src/main/java` contains the Spring Boot REST API. `api/src/main/resources` contains database initialization and configuration.
- `compose.yaml` starts the frontend, API and PostgreSQL services.
- `workspace/postgres` holds local PostgreSQL data, and `workspace/uploads` is reserved for other future uploaded files.

See [ARCHITECTURE.md](ARCHITECTURE.md) for how the services, data and user flows connect.
