# Same steps as CI. Needs only Docker.
.PHONY: test up integration verify down
test:        ## unit + architecture + ranking gate in a Java 25 container
	docker run --rm -v "$$PWD":/src -v maven-cache:/root/.m2 -w /src maven:3-eclipse-temurin-25 mvn -B verify
up:          ## build hardened image and start the stack
	docker compose up -d --build --wait --wait-timeout 180
integration: ## container-level integration tests
	./scripts/integration.sh
verify: test up integration
down:
	docker compose down -v

uat:         ## pytest user acceptance tests against the running stack (RAV4 use case)
	cd uat && python3 -m venv .venv && . .venv/bin/activate && pip install -q -r requirements.txt && pytest

lint-ci:     ## lint GitHub workflows before pushing (a broken workflow never runs)
	docker run --rm -v "$$PWD":/repo -w /repo rhysd/actionlint:latest
