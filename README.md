# Commute

Kotlin Multiplatform departure board for Didcot Parkway and London Paddington. The Kotlin/JS client uses a Ktor JVM server. The shared module contains the API types, connection and direction logic and freshness policy. The [native Android app](android/README.md) uses Compose Multiplatform and the same Cloud Run API.

## Plan tomorrow

The commute board opens on **Now**. **Tomorrow AM** shows home to work from 07:00 and **Tomorrow PM** shows work to home from 17:00. Both show two hours of scheduled departures. Edit the two start times in Settings independently of the automatic direction cutoffs. The swap button reverses the current route. Direct and Via options work in all three views.

Tomorrow means the next calendar day in Europe/London, including weekends and holidays. The app requests a dated UK start time using the optional `at=YYYY-MM-DDTHH:mm` query parameter. Timetables refresh every 15 minutes and retain announced cancellations. Scheduled times and planned platforms are shown separately from live estimates. Cached views remain subject to the 24-hour expiry.

## Run locally

With JDK 21 installed, from this folder run

```sh
MODE=demo ./gradlew :server:run
```

Open http://127.0.0.1:3000. The prebuilt distribution also works with a Java 21 runtime alone. Extract the ZIP, enter the extracted server folder and run `MODE=demo ./bin/server`. In Windows PowerShell use `$env:MODE='demo'` then `.\bin\server.bat`. The demo binds to loopback, uses illustrative times and a small station list and stores preferences locally. It has no access to Google or live rail data. The Commute tab restores automatic direction. Use Saved to add any route or a single station. Via Reading includes direct trains as well.

Run `./gradlew :shared:jvmTest :server:test :server:installDist` to test and build. With the demo running, install Playwright locally and run `node tests/browser.cjs` for Chromium checks. Set CHROME to your Chromium executable if it isn't /usr/bin/chromium. The Service Worker needs localhost or HTTPS.

## Deploy to traintimes-dev

These instructions assume a new dedicated project with billing linked, a user with project administration permissions, Terraform 1.10+, gcloud and Docker. Keep Terraform state private and backed up. The default state is local. If deploying from Cloud Shell, keep the project folder in persistent home storage. Set a project billing budget in Cloud Billing. Serverless usage, Firestore, image storage, logs and builds can incur charges.

1. Verify the [Realtime Trains API licence](https://api-portal.rtt.io) covers the account list, data retention, attribution and window sizes. Check the token's access to gb-nr, /data/stops, timeFrom and timeTo filters. The app requests 5-hour departure and 13-hour arrival ranges to match trains past midnight. Each active direct route normally uses two location lookups per refresh, or up to three when checking an empty route filter against both station boards. Connections add two more legs. Expanding a service can also trigger a lookup. Check quota and reduce usage as needed. No scraping or automatic paid subscription is used.
2. Authenticate to Google. In Cloud Shell use the signed-in session. For a local workstation run `gcloud auth login` and `gcloud auth application-default login`. Review and apply the base infrastructure from the repo root.

```sh
gcloud config set project traintimes-dev
gcloud services enable serviceusage.googleapis.com cloudresourcemanager.googleapis.com
terraform -chdir=infra init
terraform -chdir=infra validate
terraform -chdir=infra plan
terraform -chdir=infra apply
```

The initial apply provisions the London Firestore database, TTL policy, registry, runtime identity, secret container, logging metrics and APIs. It skips Cloud Run until an image is set. If a default Firestore database already exists, review its location and import it before applying. Deny client reads and writes in Firestore rules. Only the runtime service identity needs data access.

3. Add Firebase to the existing project in the Firebase console. Register a web app and enable Google in Authentication → Sign-in method. Set the support email. Keep the public web app ID and web API key for the configuration below. The key must allow Firebase Authentication and Identity Toolkit including server-side accounts:lookup. This key is public Firebase configuration. It is distinct from the secret RTT token.
4. Add the RTT credential directly to Secret Manager. In Bash run

```sh
read -rsp 'RTT token ' RTT_TOKEN
printf '%s' "$RTT_TOKEN" | gcloud secrets versions add rtt-token --data-file=-
unset RTT_TOKEN
```

5. Build the Linux container and push a uniquely tagged image. Run from the source root. Source and Docker uploads exclude infrastructure, local state and environment files.

```sh
gcloud auth configure-docker europe-west2-docker.pkg.dev
IMAGE=europe-west2-docker.pkg.dev/traintimes-dev/commute/web:$(date +%Y%m%d%H%M%S)
docker build --platform linux/amd64 -t "$IMAGE" .
docker push "$IMAGE"
echo "$IMAGE"
```

6. Create infra/terraform.tfvars with your actual values. Keep this file between deployments. Clearing the image removes the service. Set refresh_token to true only for a long-lived RTT refresh token.

```hcl
image           = "europe-west2-docker.pkg.dev/traintimes-dev/commute/web:YOUR_TAG"
allowed_emails  = ["your-google-account@example.com"]
firebase_key    = "YOUR_FIREBASE_WEB_API_KEY"
firebase_app_id = "YOUR_FIREBASE_APP_ID"
refresh_token   = false
```

Run `terraform -chdir=infra apply`. Add the output hostname to Firebase Authentication → Settings → Authorized domains. The static sign-in page and health endpoint are public. Every /api request checks the Firebase ID token with Google, a verified Google-linked account and the email allowlist. Preferences are scoped by Firebase user ID. Cloud Run requires unauthenticated invocation for the sign-in shell, which some organization policies disallow. Re-deploy after rotating the secret to start a new revision.

7. Verify /health returns OK and unauthenticated /api/preferences returns 403. Check an allowed and disallowed Google account, compare both directions and platforms against RTT and verify settings on a second device. Test a disconnected refresh and recovery. Monitor the commute metrics in Cloud Monitoring, Cloud Run latency/error rates and Firestore usage. Roll back by setting image to the previous tag and applying again.

## Data behaviour

The server stores each successful operational response as a compressed Firestore snapshot under a key encoding the endpoint and query. It ignores expired data on read, independently of asynchronous Firestore TTL deletion. Location freshness starts at 30 seconds and can increase to five minutes based on the reported hourly limit. Other operational data refreshes after 30 seconds and the stop directory refreshes after 12 hours. A failure marks fallback data stale immediately. Neither a failed request nor a browser reload extends the original 24-hour deadline. Token exchange responses stay in memory. Earlier overlapping windows and cached service details can supply partial results. The app never shifts a timetable to another date. Closed or hidden tabs do not poll.

IndexedDB keeps the latest requested boards by user and query. A previously opened board can survive a network failure while it covers the requested time. Old rows disappear as their expected departure passes. The app warns about partial data, last-known platforms and estimates. Cached data on a disconnected device cannot detect revoked account access until reconnection. Sign out to clear local records before sharing a device.

Platform predictions use planned allocations only where provided. Connections use the configured minimum, defaulting to 10 minutes, which is a personal preference. Verify changes at the station. RTT access, production Google authentication and Firestore were not tested with live credentials in the build environment.

## Troubleshooting journeys

RTT may return local train times without an offset. GB train times use Europe/London unless the timestamp already has an explicit offset or Z. An invalid time, including a local time in a daylight-saving gap or overlap without an offset, is excluded and the board marked partial. Remaining valid times stay visible.

Read recent stack traces with the following command.

```sh
gcloud logging read 'resource.type="cloud_run_revision" AND resource.labels.service_name="commute" AND severity>=WARNING AND jsonPayload.event:*' \
  --project=traintimes-dev --freshness=30m --limit=20 --format='value(timestamp,jsonPayload.message)'
```

Each diagnostic includes the endpoint, exception class and JVM frames with nested causes. The logger excludes arbitrary exception messages, query parameters and raw payloads to protect credentials. A rail fetch failure can be followed by a successful response from cached data. An invalid rail time produces at most one warning per parsed batch.
