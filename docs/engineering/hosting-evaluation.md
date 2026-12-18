# Hosting evaluation (Task 2c)

Status: PROVISIONALLY APPROVED as the leading candidate (DEC-015, 2026-12-18); validation under representative workloads is pending, see [hosting-validation-plan.md](hosting-validation-plan.md). No purchase, subscription, cloud resource or deployment was made or authorized. The hosting provider stays OPEN in [decision-log.md](../decision-log.md) until the founder approves one.

Date read: 2026-12-18. Prices are in US dollars as published, converted at 1 USD = 92.39 INR (open.er-api.com, updated 2026-12-18), before GST and other taxes. Provider prices and free-tier terms change; recheck before buying. Where I could not read a price from the provider, the row says so.

## What was measured and what was only researched

| Kind | Items |
|---|---|
| **Measured by me** | BuildLoft's own footprint (memory, CPU, start time; see [performance-baseline.md](performance-baseline.md)). Network round-trip time from this machine to provider endpoints in 8 regions. |
| **Read from provider pages or APIs** | DigitalOcean Droplet prices, AWS Lightsail bundles, AWS EC2 on-demand prices for Mumbai (AWS price file), Vultr and Linode plans (their public APIs), Render prices and free-tier rules, Oracle Always Free rules, Cloudflare R2 pricing notes. |
| **From search snippets or aggregators (lower confidence)** | AWS RDS Mumbai price, AWS Free Tier credits, Neon and Supabase free-plan limits, R2 storage price change. |
| **Not measured** | Real performance on any provider (start time, disk, CPU steal, network under load), backup restore on a candidate, maintenance hours. Those need a trial server, which needs your approval. |

## What the application needs (from measurement)

- One always-on server process. The backend takes 7 to 8 s to start on this laptop, uses about 205 to 290 MiB of memory (not heap-limited), and PostgreSQL used 44 MiB in the test. See the baseline.
- Public pages must be served by Spring Boot (DEC-002, SEO approach A), so a crawler's first request must not wait for a cold JVM. This rules out scale-to-zero platforms for the backend.
- Postgres with backups and one tested restore (release gate G1).
- Media in S3-compatible object storage (`.kiro/steering/tech.md`), kept off the app server's disk.
- Egress mostly small: the home page transfers 123 KiB.

A single 1 GB server could hold backend, database, reverse proxy and the operating system, but with little headroom (roughly 600 to 700 MiB used by my estimate, not measured on one machine). A 2 GB server leaves room for deploys and spikes.

## Latency from India

TCP connect time to a public endpoint in each region (about one network round trip). 10 samples each, median, from one Indian connection, 2026-12-18. These are provider API, storage or speed-test hosts, so they approximate, not equal, a virtual server in that region. Cloudflare's edge answering this connection was in Mumbai (`colo=BOM`).

| Region | Endpoint | Median RTT | Range |
|---|---|---|---|
| Mumbai | Vultr | 61 ms | 43 to 96 |
| Cloudflare edge (Mumbai) | cdn-cgi/trace | 66 ms | 48 to 115 |
| Mumbai | AWS ap-south-1 | 73 ms | 60 to 169 |
| Hyderabad | AWS ap-south-2 | 78 ms | 50 to 175 |
| Delhi | Vultr | 79 ms | 59 to 115 |
| Bangalore | DigitalOcean (Spaces) | 87 ms | 81 to 133 |
| Mumbai | Oracle ap-mumbai-1 | 88 ms | 64 to 114 |
| Hyderabad | Oracle ap-hyderabad-1 | 89 ms | 74 to 109 |
| Bangalore | Vultr | 91 ms | 63 to 106 |
| Chennai | Linode (object storage) | 127 ms | 62 to 183 |
| Singapore | Hetzner | 135 ms | 114 to 355 |
| Singapore | AWS ap-southeast-1 | 137 ms | 105 to 165 |
| Singapore | Vultr | 145 ms | 98 to 337 |
| Singapore | DigitalOcean (Spaces) | 146 ms | 107 to 388 |
| Singapore | Linode (object storage) | 188 ms | 126 to 323 |
| Frankfurt | Hetzner | 201 ms | 175 to 307 |
| Frankfurt | AWS eu-central-1 | 206 ms | 162 to 297 |
| N. Virginia | AWS us-east-1 | 292 ms | 268 to 345 |

Not reachable from here: the DigitalOcean and Linode speed-test host names and the Linode Mumbai object storage name (they may be retired or blocked).

Reading: an Indian region halves the round trip compared with Singapore and cuts it to a third of Europe's. A first page load needs about four round trips (TCP, TLS, request, and the follow-up asset request), so Singapore costs roughly 250 to 350 ms more than Mumbai on this connection before any server time. The ranking among Indian cities depends on the user's ISP: from here Mumbai was faster than Bangalore. Test from a college network before final choice, because your first users are students.

## Options compared

### Cost, responsiveness, latency

Monthly cost for the pilot shape: one backend plus PostgreSQL, 2 GB RAM, light traffic. INR before tax.

| # | Option | Monthly cost | Cold starts and consistency | Indian latency |
|---|---|---|---|---|
| A1 | **VPS, Vultr Mumbai/Delhi/Bangalore, 2 GB, 1 vCPU, 55 GB** | $10 = **₹924** (1 GB: $5 = ₹462) | Always on. After a restart, 7 to 8 s on this laptop's CPU, unmeasured on the VPS. Shared CPU. | 61 ms (Mumbai) |
| A2 | **VPS, DigitalOcean Bangalore, 2 GiB, 1 vCPU, 50 GB** | $12 = **₹1,109**; weekly backups +20% = $2.40 = ₹222; total about ₹1,331 | Same | 87 ms |
| A3 | **VPS, AWS Lightsail Mumbai, 2 GB, 2 vCPUs, 60 GB** | $12 = **₹1,109**, static IPv4 included. Transfer allowance is halved in Mumbai (1.5 TB). | Same | 73 ms |
| A4 | VPS, Linode/Akamai Mumbai, 2 GB | $12 = ₹1,109 (from the Linode API) | Same | Mumbai not reachable from here; Chennai 127 ms |
| A5 | VPS, Hetzner Singapore | Price not read (the Singapore SKU was not listed on the page I could read) | Same | 135 ms |
| B1 | AWS EC2 `t4g.small` Mumbai, Postgres on the same box | $0.0112/h = $8.18 = ₹755, plus disk and public IPv4 (about $3.65/month, not verified here); estimate ₹1,300 to 1,400 | Same | 73 ms |
| B2 | AWS EC2 `t4g.small` + RDS PostgreSQL `db.t4g.micro`, Mumbai | EC2 ₹755 + RDS about $0.021/h = $15.3 = ₹1,416 (aggregator figure) + storage + IPv4; estimate **₹2,800 to 3,000** | Same; managed database | 73 ms |
| C1 | Render free web service + free Postgres | ₹0 | Spins down after 15 minutes idle; wake-up takes about one minute, then our JVM start on top. Restarts at any time. 512 MB RAM. | Nearest region is Singapore (my knowledge, not verified here), 137 to 146 ms |
| C2 | Render paid: 1 CPU / 2 GB web ($25) + 1 GB Postgres ($19) | $44 = **₹4,065** | Always on | Singapore (same caveat), 137 to 146 ms |
| D | Oracle Cloud Always Free, Mumbai or Hyderabad | ₹0 | Always on, but see reclamation below | 88 ms |
| E | Free managed Postgres (Neon, Supabase) + compute elsewhere | ₹0 for the database; compute extra | Neon: compute suspends after 5 minutes idle, resumes in "a few hundred ms" per Neon. Supabase: project pauses after one week of low activity. | Region and cross-provider hop not measured |
| F | Serverless containers or Lambda | Not priced | A 7 to 8 s JVM start on first request; scale-to-zero conflicts with SEO approach A | n/a |

Media storage (all options): Cloudflare R2, S3-compatible, 10 GB free per month and no egress charge. Storage above that is $0.015/GB-month; Cloudflare's changelog announces an increase to $0.0185. Edge in Mumbai (66 ms). It can also hold database backups off the server.

### Operations: database, backup, security, scaling, hidden charges

| # | Database and storage | Backup and recovery | Security and maintenance (my estimate, not measured) | Scalability and migration | Hidden charges and expiry |
|---|---|---|---|---|---|
| A1 to A4 | PostgreSQL in a container with a volume on the server's SSD. Disk 50 to 60 GB included. | We own it. Nightly `pg_dump` to R2 plus provider snapshots (DigitalOcean backups cost 20% weekly or 30% daily of the server price; snapshots $0.06/GB-month). **No restore has been tested.** | You patch the OS, configure the firewall, SSH keys, TLS (Caddy automates certificates), and monitor. About 2 to 4 hours a month once set up; more in the first month. | Vertical resize in minutes; moving to another provider means `pg_dump` and Compose, so lock-in is low. One server is one point of failure. | SMTP port 25 is commonly blocked at these providers, so send mail through an HTTPS email API (verify per provider). Extra bandwidth beyond the allowance. Tax (GST) may be added. |
| B1 | Same as A | Same, plus EBS snapshots | More IAM and network surface; 3 to 5 hours a month | Easy path to RDS later | Public IPv4 hourly charge, EBS, data transfer out, snapshots. Free plan: up to $200 credit, ends after 6 months or when credits run out; the account then closes unless upgraded. |
| B2 | RDS manages the engine | Automated backups with retention and point-in-time restore (RDS feature). Free-tier terms differ between the RDS page (12 months) and the newer free plan (6 months); verify before relying on either | Less OS work; more AWS configuration | Best upgrade path | As B1, plus RDS storage, backup storage beyond the allowance, multi-AZ doubles the price |
| C1 | 1 GB free Postgres, **expires 30 days after creation**; 14 days grace, then deleted | **No backups** on the free database | Almost none | Easy to move; free tier is explicitly "do not use for production" in Render's documentation | Free web instance hours (750 a month), SMTP ports blocked, local files lost on every restart, bandwidth billed over the allowance |
| C2 | Managed, 1 GB | Managed backups and point-in-time recovery on paid databases | About 0.5 to 1 hour a month | Resize in the dashboard | Bandwidth, disks ($0.25/GB-month), database storage ($0.30/GB) |
| D | You run Postgres yourself on an Arm VM (A1) or on two 1 GB AMD micro VMs | Own backups; 200 GB block volume included | Same as A, plus Arm images | Capacity can be unavailable ("out of host capacity"); instances **may be reclaimed if, over 7 days, CPU p95, network and (on A1) memory use are all under 20%**. A pilot with few users will sit under those thresholds. Idle accounts can be suspended after 30 days. Always Free A1 is now 2 OCPU and 12 GB. | Card required for verification; no support on the free tier |
| E | Neon free: 1 GB storage per project, 100 CU-hours per month. Supabase free: 500 MB, shared CPU, 500 MB RAM. | Supabase free: no backups. Neon: not verified here. | Low | Compute is still needed elsewhere, adding a network hop and a second vendor | Pauses and suspends are the cost |

## Challenging my own earlier assumptions and yours

1. **"Free tiers first" (DEC-006) does not survive contact with the pilot's needs.** Every free option fails at least one hard requirement. Render's database expires in 30 days, has no backups, and the web service sleeps. Supabase pauses after a week and has no backups. Oracle is the only always-on free option, and it may reclaim a lightly used instance. The AWS free plan ends after six months, which is about when the pilot observation window ends (8 to 9 weeks of observation plus onboarding), so you would migrate under pressure. Use free tiers for development and a staging rehearsal, not for the pilot.
2. **The roadmap's pilot estimate of ₹0 to 1,000 a month is slightly low.** A 2 GB server is ₹924 to ₹1,109 before tax. With backups and tax, plan **₹1,000 to ₹1,500**. The ₹2,000 to ₹5,000 beta estimate holds.
3. **My earlier suggestion, "VPS with Docker Compose and Caddy", still looks right, but now with numbers** behind it. I considered AWS for its growth path and rejected it for the pilot: B2 costs about three times A1 and adds IAM and networking work for a solo developer. Lightsail (A3) keeps an AWS migration path for the same price as a DigitalOcean server.
4. **The "hosting spike" cannot finish on a laptop.** Everything that matters on a provider (CPU steal, disk speed, real latency from a college network, restore time) needs a running server. I propose a one-day trial on the leading candidate. Hourly billing means a 2 GB server for 24 hours costs about ₹30 to ₹40 on a ₹924 to ₹1,109 plan (my arithmetic, not a quoted price). That is a purchase, so it needs your approval. I would set a ceiling of ₹100.
5. **A single server is a single point of failure.** I recommend accepting that for the pilot, writing no uptime promises on the site, and testing the restore once before launch, because G1 requires it. High availability is not worth its cost before the pilot validates demand.
6. **Do not choose by price alone.** A1 is ₹185 cheaper than A2 a month, but DigitalOcean has integrated backups and I have no reliability data for either. The difference is small next to a lost database.

## Recommendation (PROPOSED, needs your approval)

**For the creator pilot:** one 2 GB server in an Indian region running Docker Compose with Caddy (TLS), the backend and PostgreSQL. Media and nightly encrypted `pg_dump` backups go to Cloudflare R2, so a lost server does not lose data. Put Cloudflare's free proxy in front for caching and TLS only if the cache-header work (see baseline finding 1) shows it helps.

- **First candidate:** Vultr Mumbai, 2 GB, $10 (₹924). Cheapest and the lowest measured round trip (61 ms).
- **Fallback:** DigitalOcean Bangalore, 2 GiB, $12 (₹1,109) with weekly backups, or Lightsail Mumbai if you want an AWS migration path.
- **Staging and restore rehearsal:** Oracle Always Free (₹0). Reclamation does not matter for something you can rebuild.
- **Decision rule:** pick the provider after the one-day trial measures start time, a real Lighthouse run over the internet, and a full backup-restore. Reject any provider whose restore does not complete.

**What would change this:** sustained CPU over one core (go to 4 GB or split the database); needing point-in-time recovery or no server upkeep (managed Postgres: Render paid, about ₹4,065, or AWS B2, about ₹2,900); a legal requirement on data location (the Digital Personal Data Protection rules need the legal review already listed as a launch blocker).

## Unresolved risks

| Risk | Status |
|---|---|
| Real server performance is unknown | OPEN. Needs the trial. |
| Backup restore never exercised (G1) | OPEN. Rehearse on Oracle free or the trial server. |
| Single point of failure | Accepted for the pilot if you approve. |
| Provider and R2 prices change (R2 storage is already scheduled to rise) | Recheck on the day of purchase. |
| Tax (GST) treatment per provider not verified | OPEN. |
| SMTP port blocking on VPS providers | Use an HTTPS email provider; choose it in Task 3. |
| Maintenance hours are my estimate | Measure during the first two months. |
| Data location and privacy law | Legal review before public launch (already an OPEN launch blocker). |
