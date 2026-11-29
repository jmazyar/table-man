# How TableMan works

TableMan has three services in Docker Compose. Restaurant owners use a React dashboard to configure their restaurant, menu and tables. Guests use a restaurant-specific page to browse the menu, request a reservation and place table orders.

```mermaid
flowchart LR
    Owner[Restaurant owner] --> Browser[Browser on computer or phone]
    Guest[Restaurant guest] --> Browser
    Browser -->|HTTP on port 8080| Web[Web container\nNginx + React]
    Web -->|/api requests| API[API container\nSpring Boot]
    API -->|JDBC| DB[(PostgreSQL container)]
    DB -->|bind mount| Data[workspace/postgres]
```

## Project folders

- `web/src/main.jsx` contains the React entry point, owner dashboard, guest page, QR code generation and scanner. `MenuEditor.jsx` provides menu editing, and `api.js` contains the shared HTTP client.
- `web/src/style.css` contains the responsive styles. `web/Dockerfile` builds the frontend with Vite and serves it through Nginx. `web/nginx.conf` routes API requests to the backend.
- `api/src/main/java/com/tableman` contains the Spring Boot application and REST controller. The controller validates requests, checks owner authentication and runs database queries through Spring JDBC.
- `api/src/main/resources/application.properties` maps environment variables to the database connection. `schema.sql` creates the current tables and adds columns needed by older installations when the API starts.
- `compose.yaml` defines the three services and their local configuration. `workspace/postgres` holds local database files. `workspace/uploads` is reserved for future file uploads.

## Requests between services

The browser connects to the web service at `http://localhost:8080` by default. Nginx serves the React application and sends requests beginning with `/api/` to `api:8000` on the Compose network. React uses relative `/api` URLs, so the browser does not need a separate backend address. Nginx also serves the application entry point for restaurant URLs such as `/r/<slug>`.

The API connects to PostgreSQL at `database:5432` using JDBC. The names `api` and `database` are Compose service names. Compose waits for the database health check before starting the API, and starts the web service after the API container starts.

## Owner account and restaurant setup

1. An owner registers through the dashboard. The API stores an owner record with a hashed password, a unique restaurant slug, a table count, currency, optional country and in-person payment preferences.
2. The API returns a signed login token. The browser stores it in local storage and sends it as a bearer token for owner requests. The API verifies the token and checks that the account still exists.
3. The owner can change the restaurant name, table count and currency, add, edit or remove menu items, manage categories, allergens and availability, and upload or replace photos, review orders and reservation requests, and delete the account.
4. The dashboard generates a shareable link using the current browser origin and the restaurant slug. It also creates a QR code for each table. A table code includes the table number in the link.

A restaurant is currently represented by its owner record. Tables are represented by the configured count and numbered from one through that count. Account deletion also deletes the associated menu, orders and reservations.

## Guest menu and orders

1. A guest opens `/r/<slug>` from a shared link or scans a table QR code. Existing links using the `restaurant` query parameter are also accepted.
2. React requests the restaurant name, table count, currency and menu from `GET /api/public/<slug>`. A table QR link assigns the table. Orders from the shared restaurant link default to takeaway. Owners can enable restaurant-managed delivery, which collects a name, phone number and address for staff to arrange fulfillment.
3. The guest adds menu items and submits the order. The API checks the restaurant, any supplied table number and the current menu items. It validates any selected payment preference against the restaurant settings, rejects unavailable items and calculates the total from stored prices and saves item and currency snapshots with the order.
4. The owner dashboard retrieves orders and lets the owner update their status. Refresh retrieves the latest list.

Prices are stored as integer hundredths of the selected currency. Changing currency does not convert existing menu amounts. Existing orders retain the currency recorded when they were placed.

## Reservation requests

The guest submits a name, contact, party size and future date and time on the restaurant page. The browser sends the time with a UTC offset, and PostgreSQL stores it as a timestamp with time zone. The API saves the request with `pending` status. The owner can mark it confirmed, declined or cancelled in the dashboard and must contact the guest directly. The current app does not check table availability or send notifications.

## Database and local storage

PostgreSQL stores owners, menu items and their optional JPEG or PNG photos, orders and reservation requests. Menu photos are limited to 5 MB and are included in database backups. `workspace/postgres` is mounted into the database container, so data survives container recreation and `docker compose down`. The directory is excluded from Git. Use a PostgreSQL-aware backup such as `pg_dump` before migrations or upgrades.

The uploads directory is mounted into the API container but has no upload feature yet. Owner passwords are stored as hashes. The signing secret and database password are configured through environment variables. The Compose defaults are for local development.

## Moving toward cloud deployment

The API container accepts `JDBC_DATABASE_URL`, `DB_USER`, `DB_PASSWORD` and `JWT_SECRET`. These settings can point the API to a managed PostgreSQL database such as Amazon RDS. The web and API containers could be deployed to a container platform such as AWS ECS Fargate with suitable networking and HTTPS. This repository does not provision or configure AWS resources, managed secrets, backups or a production deployment.

## Service requests and reports

Guests at a table can request assistance, water or the bill. The API stores requests in `service_requests`, and restaurant staff can mark them done in the dashboard. The dashboard refreshes every 15 seconds. The reports endpoint groups completed order totals by currency. A bill request is a service request and does not process payment.

## Dining room

The `restaurant_tables` table stores a staff-selected status per restaurant and table number. Existing tables default to available. The table grid combines those statuses with counts of active orders and open requests. Staff can submit a table order from the dashboard using the existing ordering endpoint. Status does not represent a booking, a bill or a paid table session.

Payment preferences on an order are informational and do not indicate payment. Country selection does not automatically change currency, enable providers or determine taxes.
