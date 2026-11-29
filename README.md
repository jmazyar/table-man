# TableLane

A first-stage restaurant ordering application. Restaurant owners create an account, configure tables, build a menu, print a QR code for each table and manage incoming orders. Guests scan a table QR code, view the menu and submit an order.

## Run locally

Install Docker and Docker Compose. From this directory run:

```sh
docker compose up --build
```

Open http://localhost:8080. Register an account, add menu items and print table codes. PostgreSQL data is stored in `workspace/postgres` inside the project folder. This directory is excluded from Git. The `workspace/uploads` directory is reserved for future uploaded files. To stop the app, run `docker compose down`.

Each restaurant has a shareable menu link in the dashboard. Table QR codes open the menu with the table preselected. The home page offers a camera scanner, which requires HTTPS or localhost and camera permission. Phone cameras can also scan the codes directly. QR codes and restaurant links use the address in the owner's browser. To scan from another device, open the dashboard using a hostname reachable by that device. HTTPS and a publicly reachable hostname are required for an internet deployment. Prices are displayed in euros.

## Configuration

Set `DB_PASSWORD` and `JWT_SECRET` in a local `.env` file before deploying. The defaults in Compose are for local development only. Set `PORT` to change the exposed port. Use a PostgreSQL-aware backup such as `pg_dump` before migration or upgrades. The `workspace/postgres` directory contains the live database and is managed by the container.

## Current scope

The application contains a web frontend, an API service and PostgreSQL containers. Its responsive web interface works in modern Android and iPhone browsers. Native apps, reservations, image uploads, payment processing, account recovery, production security hardening and independently deployable business microservices are future work. Guest orders are anonymous and table QR links are reusable. Run behind HTTPS and add authentication safeguards before exposing it publicly.
