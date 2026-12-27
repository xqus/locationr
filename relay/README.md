# Locationr relay

Passes live positions between friends who use Locationr. The positions are encrypted on the phone,
and the relay can't read them. It keeps only the newest message from each sender, in memory, until
sharing ends. Its log holds only totals, and no addresses or requests.

## Run it

You need Docker with Compose, a domain name that points to your server, and
[compose.yaml](compose.yaml) from this folder. The app requires HTTPS.

**If you already have a reverse proxy**, start the relay and point the proxy to `http://127.0.0.1:8080`:

    docker compose up -d

The proxy must add the caller's address to `X-Forwarded-For`, because the relay limits requests per
address. Caddy and Traefik do this by themselves. In nginx, add
`proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;`. While a phone shows the map it keeps a
connection open, so the proxy must not end silent ones within 45 seconds. If your proxy runs in a container,
put it on the same Docker network and use `http://relay:8080`.

**If you don't**, Compose can also start Caddy, which gets a certificate by itself. Ports 80 and 443
must be open:

    RELAY_DOMAIN=relay.example.com docker compose --profile https up -d

**Check it** from another machine. This should print `204`:

    curl -s -o /dev/null -w '%{http_code}\n' https://relay.example.com/health

**Update it** with the command below. If you use Caddy from here, add `--profile https` to both parts
and set `RELAY_DOMAIN` as before. The relay forgets its messages when it restarts, and the phones send new ones by themselves.

    docker compose pull && docker compose up -d

Turn off your proxy's access log for this domain if you don't want it to keep callers' IP addresses.

## The log

The relay writes a line like this each minute:

    status: connections=2 mailboxes=5 callers=3 received=12 pushed=9 fetched=4 deleted=0 refused=0 memory=11MB uptime=3h5m0s

`connections` are the phones that wait for news now, and `mailboxes` the messages it holds. The others are
about the last minute: `callers` is how many addresses sent a request, `received` the messages from phones,
`pushed` those sent on over open connections, `fetched` how often a phone asked for one, and `refused`
the requests over a limit. Messages that go to several phones count once for each.

## The image

`ghcr.io/xqus/locationr-relay` is for amd64 and arm64. GitHub Actions tests the relay and publishes the
image each time it changes on `main`. `latest` is the newest, and `sha-` with the start of a commit is the
image from that commit. If the repository has a secret named `PORTAINER_WEBHOOK`, that address is called
afterwards, so that Portainer can fetch the new image. To build it yourself, run `docker build -t ghcr.io/xqus/locationr-relay .` here.

## Settings

| Variable | Default | Meaning |
| --- | --- | --- |
| `TRUST_PROXY` | `false` (`true` in `compose.yaml`) | Take the caller's address from `X-Forwarded-For`. Only behind a proxy. |
| `REQUESTS_PER_MINUTE` | `120` | Limit per caller |
| `MAX_MAILBOXES` | `10000` | Messages kept at once, up to 256 bytes each |
| `MAX_CONNECTIONS` | `1000` | Phones that can wait for news at once. Others ask now and then instead. |
| `PORT` | `8080` | Port inside the container |

[PROTOCOL.md](PROTOCOL.md) describes the messages. Test the code with `go test ./...`.
