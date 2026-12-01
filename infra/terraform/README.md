# Infrastructure as code (Terraform, GCP)

Mirrors the local compose stack on Google Cloud, Toronto region.

| Local (compose) | GCP (this module) |
| --- | --- |
| app container | Cloud Run v2 service, 1 instance, CPU always on |
| Postgres | Cloud SQL Postgres 17, private IP only, PITR backups |
| floci Pub/Sub | Pub/Sub topics, subscriptions and dead-letter topics for listing events and for the alert queue |
| floci Firestore | Firestore (native mode) |
| Prometheus and Grafana | Cloud Monitoring alert policies (latency, listing and alert dead letters). The outbox-backlog and projection-lag rules in `ops/alerts.yml` have no Cloud Monitoring equivalent yet |
| demo credentials | Secret Manager, runtime service account with least privilege |
| none | Artifact Registry, workload identity federation for GitHub Actions |

```bash
cd infra/terraform
terraform init
terraform plan  -var-file=environments/staging.tfvars
terraform apply -var-file=environments/staging.tfvars
```

After the first apply, set the GitHub repository variables `GCP_PROJECT`, `GCP_WIF_PROVIDER` and `GCP_DEPLOY_SA` from the outputs. CD then deploys images with `gcloud run deploy`; Terraform owns the service shape, CD owns the image (changing `image` by hand in Terraform pins it).

Notes
- Not deploy-ready yet: the app's `gcp` adapters only speak to the floci emulator (plaintext, no credentials), so Cloud Run needs Application Default Credentials support first (task T27). The Pub/Sub service agent also still needs publisher/subscriber grants for the dead-letter topics.
- One Cloud Run instance on purpose: the Lucene index is in memory. See docs/adr/0005 for the scale-out path.
- LLM keys: set `enable_llm_parser = true`, then add secret versions by hand (`gcloud secrets versions add`). Values never enter Terraform state.
- Before first use create a GCS bucket for remote state and enable the `backend "gcs"` block in `versions.tf`.

Security notes
- GitHub trust: the workload identity provider only accepts this repository, the `main` branch and the GitHub environment matching the deployment (`staging` or `production`), so environment reviewers gate production credentials. Also pin the numeric repository id if the repo could be renamed or recreated.
- IAM: the deployer has resource-level grants (one Artifact Registry repo, one Cloud Run service) plus `serviceAccountUser` on the runtime account only.
- Database: private IP only, TLS required (`ssl_mode = ENCRYPTED_ONLY`, `sslmode=require`). The generated DB password is stored in Terraform state: enable the encrypted GCS backend before the first apply and restrict access to it. Next step: Cloud SQL IAM authentication, which removes the password.
