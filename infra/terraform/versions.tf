terraform {
  required_version = ">= 1.9"

  required_providers {
    google = {
      source  = "hashicorp/google"
      version = "~> 8.12"
    }
    random = {
      source  = "hashicorp/random"
      version = "~> 3.6"
    }
  }

  # Remote state: create the bucket once, then uncomment.
  # backend "gcs" {
  #   bucket = "<project>-tfstate"
  #   prefix = "listing-monitor"
  # }
}

provider "google" {
  project = var.project_id
  region  = var.region
}
