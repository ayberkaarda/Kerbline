# Kerbline

Real-time courier dispatch: it gives delivery orders to moving couriers and keeps the times that recipients were promised.

> **Under construction.** Five of six phases are done: orders, couriers and positions, travel times on the streets of a city, three planning strategies with [a comparison](docs/strategies.md), offers, reassignment, manual override and live streams, and zones that several instances share, with [measurements](docs/benchmarks.md) of failures and load. See [docs/architecture.md](docs/architecture.md) for how it is built and [docs/adr](docs/adr) for the reasons.

```bash
docker compose up -d --build --wait server
scripts/smoke.sh
```

The API document is at <http://localhost:8080/docs>. The key of the demo is `demo-admin-key-change-me-0123456789`.

## License

The code is under the [MIT license](LICENSE). The road file in `geo/src/main/resources/maps` is made from [OpenStreetMap](https://www.openstreetmap.org/copyright) data, © OpenStreetMap contributors, and is available under the [Open Database License 1.0](https://opendatacommons.org/licenses/odbl/1-0/).
