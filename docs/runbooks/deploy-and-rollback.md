# Runbook: deploy, canary and rollback

**Status: not exercised.** The CD workflow (`.github/workflows/cd.yml`) has never run, Terraform has never been applied, and
`scripts/canary-check.sh` is a placeholder that only prints a message. The `gcp` adapters also work only against the floci
emulator, so a real Cloud Run deploy cannot work yet (task T27). Use this page as the intended procedure, and update it after the first real deploy.

## Prerequisites (once)
Terraform applied for the environment (`infra/terraform`, see its README), GitHub variables `GCP_PROJECT`, `GCP_WIF_PROVIDER`
and `GCP_DEPLOY_SA` set from the outputs, GitHub environments `staging` and `production` created (production with required
reviewers), and branch protection requiring the `CI gate` check.

## Release
1. Make sure `CI` is green for the commit you want (the workflow refuses to deploy otherwise).
2. Actions, workflow `CD`, Run workflow on `main`.
3. `deploy-staging` builds the image, tags it with the commit SHA, deploys `listing-monitor-staging` and runs
   `scripts/smoke.sh` against it.
4. `release-production` waits for approval, deploys a no-traffic revision tagged `canary`, sends 10% of traffic to it, runs
   `scripts/canary-check.sh`, then promotes to 100%.

## Rollback
- Automatic: if the canary check or any later step fails, the `Roll back the canary` step sets `canary=0` and the previous
  revision keeps all traffic.
- Manual, after promotion: shift traffic to the previous revision.
  ```bash
  gcloud run revisions list --service listing-monitor --region northamerica-northeast2
  gcloud run services update-traffic listing-monitor --region northamerica-northeast2 --to-revisions <previous-revision>=100
  ```
- The image is tagged by commit SHA, so to redeploy an older version run `CD` on the older commit (its CI must have been green).

## Verify
`/health` on the service URL returns UP, `./scripts/smoke.sh <url>` ends green, and the dashboards show normal alert latency
and error rate.

## Before the first real release
Make `canary-check.sh` query Cloud Monitoring for the canary revision (p95 alert latency under 60 s, 5xx rate under 1% over
10 minutes) and exit non-zero otherwise; add Application Default Credentials support to the GCP adapters (T27); grant the
Pub/Sub service agent publisher and subscriber on the dead-letter topics.
