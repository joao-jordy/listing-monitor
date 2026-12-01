variable "project_id" {
  description = "GCP project that hosts the environment."
  type        = string
}

variable "region" {
  description = "Primary region (Toronto)."
  type        = string
  default     = "northamerica-northeast2"
}

variable "environment" {
  description = "Environment name, used in resource names (staging or production)."
  type        = string
  default     = "staging"

  validation {
    condition     = contains(["staging", "production"], var.environment)
    error_message = "environment must be staging or production."
  }
}

variable "image" {
  description = "Container image to deploy, e.g. <region>-docker.pkg.dev/<project>/apps/listing-monitor:<sha>. CD passes the commit SHA."
  type        = string
  default     = "us-docker.pkg.dev/cloudrun/container/hello"
}

variable "github_repository" {
  description = "owner/repo allowed to deploy through workload identity federation."
  type        = string
  default     = "joao-jordy/listing-monitor"
}

variable "db_tier" {
  description = "Cloud SQL machine tier."
  type        = string
  default     = "db-custom-1-3840"
}

variable "enable_llm_parser" {
  description = "Mount the LLM API key secrets into the service. Secret values are added out of band."
  type        = bool
  default     = false
}

variable "alert_email" {
  description = "Email for alert notifications."
  type        = string
  default     = ""
}
