# Domain-dependent configuration

Decision: DEC-017. BuildLoft is an independent product. The production domain is undecided and will be bought later. Until then development uses `localhost`, and no setting that depends on the domain may be written into code, migrations, templates or tests.

Rule for every task: read the value from validated configuration (`buildloft.*`), provide a safe development default only in the `local` profile, and make production startup fail if the value is missing or unsafe (for example `http://`, `localhost`, a wildcard origin).

| Setting | Property (planned) | Owner task | Status |
|---|---|---|---|
| Public frontend base URL | `buildloft.public-base-url` | Task 2a | Done (required, validated as http or https) |
| Backend base URL | `buildloft.api-base-url` | first task that needs it | Planned |
| Allowed CORS origins | `buildloft.cors.allowed-origins` | Task 4 (identity, first browser-facing API with cookies) | Planned. The dev setup uses a same-origin proxy, so no CORS is needed locally. |
| Email sender identity (address and display name) | `buildloft.email.from-address` and `buildloft.email.from-name` | Task 3 | Done in this task |
| Email verification and password reset links | `buildloft.email.link-base-url` (defaults to `public-base-url`) | Task 3 builds the link helper; Task 4 uses it | Done in this task |
| OAuth redirect URLs | `buildloft.oauth.redirect-base-url` | later, only if OAuth is approved | Not started |
| SEO canonical URLs and sitemap URLs | `buildloft.seo.canonical-base-url` | Task 7 | Planned |
| Cookie domain, secure and same-site flags | `server.servlet.session.cookie.*` and `buildloft.cookies.*` | Task 4 | Planned |

Production guard added in Task 3: with `buildloft.environment=PRODUCTION`, startup fails unless `public-base-url` and the email link base URL use `https` and do not point at a loopback or private host. Further guards are added by the owner tasks above.

Nothing here authorizes buying a domain, configuring DNS or registering a paid service.

