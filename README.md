# Kerbline

Real-time courier dispatch: it gives delivery orders to moving couriers and keeps the times that recipients were promised.

> **Under construction.** The first of six phases is done: orders, couriers, positions and the nearest courier. See [docs/architecture.md](docs/architecture.md) for how it is built and [docs/adr](docs/adr) for the reasons.

```bash
docker compose up -d --build --wait server
scripts/smoke.sh
```

The API document is at <http://localhost:8080/docs>. The key of the demo is `demo-admin-key-change-me-0123456789`.

## License

[MIT](LICENSE)
