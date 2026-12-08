SHELL=/bin/bash

DC_RELEASE_IMAGE=descoped/data-collector:latest
DC_LOCAL_IMAGE=data-collector:dev
DC_PORT=9990
# The bearer token the server requires, and Prometheus sends: made once as the secret file .dc-secrets/bearer-token,
# which git ignores, and which the server reads with the secrets provider mounted from /dc-secrets. Write your own
# token there to use another. The directory and the file can be read by all, as the container's user (10001) must.
DC_TOKEN := $(shell [ -s .dc-secrets/bearer-token ] || (mkdir -p .dc-secrets && openssl rand -hex 32 > .dc-secrets/bearer-token && chmod 755 .dc-secrets && chmod 644 .dc-secrets/bearer-token); cat .dc-secrets/bearer-token)
export DC_TOKEN

.PHONY: default
default: | help

.PHONY: help
help:
	@grep -E '^[a-zA-Z_-]+:.*?## .*$$' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*?## "}; {printf "\033[36m%-40s\033[0m %s\n", $$1, $$2}'

#
# docker-compose postgres
#

.PHONY: pull-postgres
pull-postgres: ## Pull images
	@WORKDIR=$(PWD) PROFILE=postgres DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-postgres.yml pull

.PHONY: start-postgres
start-postgres: ## Start postgres
	@WORKDIR=$(PWD) PROFILE=postgres DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-postgres.yml up -d

.PHONY: start-postgres-with-console
start-postgres-with-console: ## Start postgres with console
	@WORKDIR=$(PWD) PROFILE=postgres DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-postgres.yml up

.PHONY: tail-postgres
tail-postgres: ## Tail postgres
	@WORKDIR=$(PWD) PROFILE=postgres DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-postgres.yml logs -f

.PHONY: stop-postgres
stop-postgres: ## Stop postgres
	@WORKDIR=$(PWD) PROFILE=postgres DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-postgres.yml down

.PHONY: stop-postgres-clean
stop-postgres-clean: ## Stop postgres and remove anonymous volumes
	@WORKDIR=$(PWD) PROFILE=postgres DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-postgres.yml down -v

.PHONY: remove-postgres
remove-postgres: ## Remove postgres
	@WORKDIR=$(PWD) PROFILE=postgres DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-postgres.yml rm

.PHONY: open-postgres-adminer
open-postgres-adminer: ## Open a web based DB admin tool in your browser
	@open http://localhost:8980/?pgsql=172.17.0.1:15432&username=rdc&db=rdc

#
# docker-compose gcs
#

.PHONY: pull-gcs
pull-gcs: ## Pull images
	@WORKDIR=$(PWD) PROFILE=gcs DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-gcs.yml pull

.PHONY: start-gcs
start-gcs: ## Start gcs
	@WORKDIR=$(PWD) PROFILE=gcs DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-gcs.yml up -d

.PHONY: tail-gcs
tail-gcs: ## Tail gcs
	@WORKDIR=$(PWD) PROFILE=gcs DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-gcs.yml logs -f

.PHONY: stop-gcs
stop-gcs: ## Stop gcs
	@WORKDIR=$(PWD) PROFILE=gcs DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-gcs.yml down

.PHONY: stop-gcs-clean
stop-gcs-clean: ## Stop gcs and remove anonymous volumes
	@WORKDIR=$(PWD) PROFILE=gcs DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-gcs.yml down -v

.PHONY: remove-gcs
remove-gcs: ## Remove gcs
	@WORKDIR=$(PWD) PROFILE=gcs DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-gcs.yml rm

.PHONY: open-gcs-adminer
open-gcs-adminer: ## Open a web based DB admin tool in your browser
	@open http://localhost:8980/?pgsql=172.17.0.1:15432&username=rdc&db=rdc

#
# docker-compose s3
#

.PHONY: pull-s3
pull-s3: ## Pull images
	@WORKDIR=$(PWD) PROFILE=s3 DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-s3.yml pull

.PHONY: start-s3
start-s3: ## Start s3
	@WORKDIR=$(PWD) PROFILE=s3 DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-s3.yml up -d

.PHONY: tail-s3
tail-s3: ## Tail s3
	@WORKDIR=$(PWD) PROFILE=s3 DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-s3.yml logs -f

.PHONY: stop-s3
stop-s3: ## Stop s3
	@WORKDIR=$(PWD) PROFILE=s3 DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-s3.yml down

.PHONY: stop-s3-clean
stop-s3-clean: ## Stop s3 and remove anonymous volumes
	@WORKDIR=$(PWD) PROFILE=s3 DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-s3.yml down -v

.PHONY: remove-s3
remove-s3: ## Remove s3
	@WORKDIR=$(PWD) PROFILE=s3 DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-s3.yml rm

#
# docker-compose filesystem
#

.PHONY: pull-filesystem
pull-filesystem: ## Pull images
	@WORKDIR=$(PWD) PROFILE=filesystem DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-filesystem.yml pull

.PHONY: start-filesystem
start-filesystem: ## Start filesystem
	@WORKDIR=$(PWD) PROFILE=filesystem DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-filesystem.yml up -d

.PHONY: start-filesystem-with-console
start-filesystem-with-console: ## Start filesystem
	@WORKDIR=$(PWD) PROFILE=filesystem DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-filesystem.yml up

# The content encryption key of the filesystem-secrets setup, made once: 32 random bytes, which the container
# (uid 10001) reads from the read-only mount /secrets.
SECRETS_DIR=profile/filesystem-secrets/secrets

.PHONY: filesystem-secrets-files
filesystem-secrets-files:
	@mkdir -p $(SECRETS_DIR) profile/filesystem-secrets/certs
	@[ -s $(SECRETS_DIR)/content-key ] || openssl rand 32 > $(SECRETS_DIR)/content-key
	@chmod 755 $(SECRETS_DIR) && chmod 644 $(SECRETS_DIR)/content-key

.PHONY: start-filesystem-using-secrets-with-console
start-filesystem-using-secrets-with-console: filesystem-secrets-files ## Start filesystem with encryption, its key from a mounted file
	@WORKDIR=$(PWD) PROFILE=filesystem-secrets DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-filesystem-secrets.yml up

.PHONY: tail-filesystem
tail-filesystem: ## Tail filesystem
	@WORKDIR=$(PWD) PROFILE=filesystem DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-filesystem.yml logs -f

.PHONY: stop-filesystem
stop-filesystem: ## Stop filesystem
	@WORKDIR=$(PWD) PROFILE=filesystem DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-filesystem.yml down -v

.PHONY: remove-filesystem
remove-filesystem: ## remove filesystem
	@WORKDIR=$(PWD) PROFILE=filesystem DC_IMAGE=${DC_RELEASE_IMAGE} docker compose -f docker-compose-filesystem.yml rm

#
# build data collector dev image
#

.PHONY: build-data-collector-dev-image
build-data-collector-dev-image: ## Build data collector dev image
	@cd .. && ./mvnw -pl data-collector-server -am clean package -DskipTests && cd data-collector-server && docker build -t ${DC_LOCAL_IMAGE} --target debug .

.PHONY: update-data-collector-dev-image
update-data-collector-dev-image: ## Update data collector dev image
	@cd ../data-collector-server && docker build -t ${DC_LOCAL_IMAGE} --target debug .

#
# docker-compose postgres-dev
#

.PHONY: start-postgres-dev
start-postgres-dev: ## Start postgres-dev
	@WORKDIR=$(PWD) PROFILE=postgres DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-postgres.yml up -d

.PHONY: start-postgres-dev-with-console
start-postgres-dev-with-console: ## Start postgres-dev-with-console
	@WORKDIR=$(PWD) PROFILE=postgres DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-postgres.yml up

.PHONY: tail-postgres-dev
tail-postgres-dev: ## Tail postgres-dev
	@WORKDIR=$(PWD) PROFILE=postgres DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-postgres.yml logs -f

.PHONY: stop-postgres-dev
stop-postgres-dev: ## Stop postgres-dev
	@WORKDIR=$(PWD) PROFILE=postgres DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-postgres.yml down

.PHONY: stop-postgres-dev-clean
stop-postgres-dev-clean: ## Stop postgres-dev and remove anonymous volumes
	@WORKDIR=$(PWD) PROFILE=postgres DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-postgres.yml down -v

.PHONY: remove-postgres-dev
remove-postgres-dev: ## Remove postgres-dev
	@WORKDIR=$(PWD) PROFILE=postgres DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-postgres.yml rm

#
# docker-compose s3-dev
#

.PHONY: start-s3-dev
start-s3-dev: ## Start s3-dev
	@WORKDIR=$(PWD) PROFILE=s3 DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-s3.yml up -d

.PHONY: tail-s3-dev
tail-s3-dev: ## Tail s3-dev
	@WORKDIR=$(PWD) PROFILE=s3 DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-s3.yml logs -f

.PHONY: stop-s3-dev
stop-s3-dev: ## Stop s3-dev
	@WORKDIR=$(PWD) PROFILE=s3 DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-s3.yml down

.PHONY: stop-s3-dev-clean
stop-s3-dev-clean: ## Stop s3-dev and remove anonymous volumes
	@WORKDIR=$(PWD) PROFILE=s3 DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-s3.yml down -v

.PHONY: remove-s3-dev
remove-s3-dev: ## Remove s3-dev
	@WORKDIR=$(PWD) PROFILE=s3 DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-s3.yml rm

#
# docker-compose gcs-dev
#

.PHONY: start-gcs-dev
start-gcs-dev: ## Start gcs-dev
	@WORKDIR=$(PWD) PROFILE=gcs DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-gcs.yml up -d

.PHONY: tail-gcs-dev
tail-gcs-dev: ## Tail gcs-dev
	@WORKDIR=$(PWD) PROFILE=gcs DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-gcs.yml logs -f

.PHONY: stop-gcs-dev
stop-gcs-dev: ## Stop gcs-dev
	@WORKDIR=$(PWD) PROFILE=gcs DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-gcs.yml down

.PHONY: stop-gcs-dev-clean
stop-gcs-dev-clean: ## Stop gcs-dev and remove anonymous volumes
	@WORKDIR=$(PWD) PROFILE=gcs DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-gcs.yml down -v

.PHONY: remove-gcs-dev
remove-gcs-dev: ## Remove gcs-dev
	@WORKDIR=$(PWD) PROFILE=gcs DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-gcs.yml rm


#
# docker-compose filesystem-dev
#

.PHONY: pull-filesystem-dev
pull-filesystem-dev: ## Pull images
	@WORKDIR=$(PWD) PROFILE=filesystem DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-filesystem.yml pull

.PHONY: start-filesystem-dev
start-filesystem-dev: ## Start filesystem
	@WORKDIR=$(PWD) PROFILE=filesystem DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-filesystem.yml up -d

.PHONY: start-filesystem-with-console-dev
start-filesystem-with-console-dev: ## Start filesystem
	@WORKDIR=$(PWD) PROFILE=filesystem DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-filesystem.yml up

.PHONY: start-filesystem-using-secrets-with-console-dev
start-filesystem-using-secrets-with-console-dev: filesystem-secrets-files ## Start filesystem with encryption, its key from a mounted file, dev
	@WORKDIR=$(PWD) PROFILE=filesystem-secrets DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-filesystem-secrets.yml up

.PHONY: tail-filesystem-dev
tail-filesystem-dev: ## Tail filesystem
	@WORKDIR=$(PWD) PROFILE=filesystem DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-filesystem.yml logs -f

.PHONY: stop-filesystem-dev
stop-filesystem-dev: ## Stop filesystem
	@WORKDIR=$(PWD) PROFILE=filesystem DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-filesystem.yml down -v

.PHONY: remove-filesystem-dev
remove-filesystem-dev: ## remove filesystem
	@WORKDIR=$(PWD) PROFILE=filesystem DC_IMAGE=${DC_LOCAL_IMAGE} docker compose -f docker-compose-filesystem.yml rm

#
# execute consumer specifications
#

.PHONY: collect-freg-playground
collect-freg-playground: ## Collect freg playground
	@curl -H 'Authorization: Bearer ${DC_TOKEN}' -X PUT -i 'localhost:${DC_PORT}/tasks?read-ahead=1500' -H 'content-type: text/plain; charset=utf-8' --data-binary @specs/ske-freg-playground-spec.dc

.PHONY: collect-freg-konsument-test
collect-freg-konsument-test: ## Collect konsument test
	@curl -H 'Authorization: Bearer ${DC_TOKEN}' -X PUT -i 'localhost:${DC_PORT}/tasks?read-ahead=1500' -H 'content-type: text/plain; charset=utf-8' --data-binary @specs/ske-freg-konsument-test-spec.dc

.PHONY: collect-freg-bulk-uttrekk-prod
collect-freg-bulk-uttrekk-prod: ## Collect freg bulk uttrekk
	@curl -H 'Authorization: Bearer ${DC_TOKEN}' -X PUT -i 'localhost:${DC_PORT}/tasks?read-ahead=100000' -H 'content-type: text/plain; charset=utf-8' --data-binary @specs/ske-freg-bulk-uttrekk-spec.dc

.PHONY: collect-sirius-person-utkast
collect-sirius-person-utkast: ## Collect sirius person utkast
	@curl -H 'Authorization: Bearer ${DC_TOKEN}' -X PUT -i 'localhost:${DC_PORT}/tasks?read-ahead=150' -H 'content-type: text/plain; charset=utf-8' --data-binary @specs/ske-sirius-person-spec.dc

.PHONY: collect-sirius-person-fastsatt
collect-sirius-person-fastsatt: ## Collect sirius person fastsatt
	@curl -H 'Authorization: Bearer ${DC_TOKEN}' -X PUT -i 'localhost:${DC_PORT}/tasks?read-ahead=150&event=fastsatt' -H 'content-type: text/plain; charset=utf-8' --data-binary @specs/ske-sirius-person-spec.dc

.PHONY: collect-tvinn-test
collect-tvinn-test: ## Collect tvinn Test
	@curl -H 'Authorization: Bearer ${DC_TOKEN}' -X PUT -i 'localhost:${DC_PORT}/tasks?read-ahead=150' -H 'content-type: text/plain; charset=utf-8' --data-binary @specs/toll-tvinn-test-spec.dc

.PHONY: collect-tvinn-api-test
collect-tvinn-api-test: ## Collect tvinn API-test
	@curl -H 'Authorization: Bearer ${DC_TOKEN}' -X PUT -i 'localhost:${DC_PORT}/tasks?read-ahead=150' -H 'content-type: text/plain; charset=utf-8' --data-binary @specs/toll-tvinn-api-test-spec.dc

.PHONY: collect-altinn-test
collect-altinn-test: ## Collect Altinn 3 Test
	@curl -H 'Authorization: Bearer ${DC_TOKEN}' -X PUT -i localhost:${DC_PORT}/tasks -H 'content-type: text/plain; charset=utf-8' --data-binary @specs/altinn3-test-spec.dc

.PHONY: collect-moveit-test
collect-moveit-test: ## Collect MoveIt Test
	@curl -H 'Authorization: Bearer ${DC_TOKEN}' -X PUT -i 'localhost:${DC_PORT}/tasks?read-ahead=8' -H 'content-type: text/plain; charset=utf-8' --data-binary @specs/moveit-test-spec.dc

.PHONY: collect-enheter-test
collect-enheter-test: ## Collect enheter test
	@curl -H 'Authorization: Bearer ${DC_TOKEN}' -X PUT -i 'localhost:${DC_PORT}/tasks?limit=499&read-ahead=30' -H 'content-type: text/plain; charset=utf-8' --data-binary @specs/enhetsregisteret-test-spec.dc

.PHONY: collect-enheter-download
collect-enheter-download: ## Collect enheter download (huge file)
	@curl -H 'Authorization: Bearer ${DC_TOKEN}' -X PUT -i localhost:${DC_PORT}/tasks -H 'content-type: text/plain; charset=utf-8' --data-binary @specs/enhetsregisteret-download-spec.dc

.PHONY: list-tasks
list-tasks: ## List running tasks
	@curl -H 'Authorization: Bearer ${DC_TOKEN}' -X GET localhost:${DC_PORT}/tasks && printf "\n"

.PHONY: cancel-task
cancel-task: ## Cancel running tasks 'make cancel-task'
	@echo "curl -H 'Authorization: Bearer $$(cat .dc-secrets/bearer-token)' -X DELETE -i localhost:${DC_PORT}/tasks/TASK_ID"

.PHONY: health
health: ## Health
	@curl -H 'Authorization: Bearer ${DC_TOKEN}' -X GET localhost:${DC_PORT}/health

.PHONY: health-all
health-all: ## Health show all
	@curl -H 'Authorization: Bearer ${DC_TOKEN}' -X GET localhost:${DC_PORT}/health?all

.PHONY: health-alive
health-alive: ## Health Alive
	@curl -H 'Authorization: Bearer ${DC_TOKEN}' -X GET -i localhost:${DC_PORT}/health/alive

.PHONY: health-ready
health-ready: ## Health Ready
	@curl -H 'Authorization: Bearer ${DC_TOKEN}' -X GET -i localhost:${DC_PORT}/health/ready
