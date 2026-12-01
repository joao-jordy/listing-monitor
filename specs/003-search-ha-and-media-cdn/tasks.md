# Tasks: Search cache, index HA, media CDN (all open)

- [ ] H01 Measure baseline: search p95, cache hit ratio, cold-start time of the index
- [ ] H02 Index-version cache key and wider TTL in SearchService
- [ ] H03 Index bootstrap from the catalog + readiness gate
- [ ] H04 Per-replica subscription for the index, competing consumers or durable dedupe for matching
- [ ] H05 Chaos test: kill a replica under load
- [ ] H06 Decide shared cache (Memorystore) from H01/H05 data
- [ ] M01 Media fields on the listing event and catalog schema
- [ ] M02 Signed-URL upload endpoint + bucket + Cloud CDN in Terraform
- [ ] M03 Transcoding and image variants pipeline
