ARG PACKER_VERSION=v0.0.6
ARG PACKER_SHA256=7778700902c214b97b5079d84f1f43f889a7b38b3c1fa0786fdca765b139197b

FROM golang:1.26.5-bookworm AS build
WORKDIR /src
COPY worker/go.mod worker/go.sum ./
RUN go mod download
COPY worker/ ./
RUN CGO_ENABLED=0 GOOS=linux go build -trimpath -o /out/packing-worker ./cmd/packing-worker

# The engine repository is private, so its release assets need a token that can read it.
# Pass one as a BuildKit secret: docker build --secret id=packer_token,env=PACKER_TOKEN ...
# Without the secret the build falls back to the public download URL.
FROM golang:1.26.5-bookworm AS engine
ARG PACKER_VERSION
ARG PACKER_SHA256
ARG PACKER_REPO=furby73/3d-packing-core
RUN apt-get update \
 && apt-get install -y --no-install-recommends jq \
 && rm -rf /var/lib/apt/lists/*
RUN --mount=type=secret,id=packer_token \
    set -eu; \
    mkdir -p /out; \
    if [ -s /run/secrets/packer_token ]; then \
        auth="Authorization: Bearer $(cat /run/secrets/packer_token)"; \
        asset="$(curl -fsSL --retry 3 -H "$auth" -H "Accept: application/vnd.github+json" \
                     "https://api.github.com/repos/${PACKER_REPO}/releases/tags/${PACKER_VERSION}" \
                 | jq -er '.assets[] | select(.name == "packer-linux") | .url')"; \
        curl -fsSL --retry 3 -o /out/packer -H "$auth" -H "Accept: application/octet-stream" "$asset"; \
    else \
        curl -fsSL --retry 3 -o /out/packer \
             "https://github.com/${PACKER_REPO}/releases/download/${PACKER_VERSION}/packer-linux"; \
    fi; \
    echo "${PACKER_SHA256}  /out/packer" | sha256sum -c -; \
    chmod 0755 /out/packer

FROM gcr.io/distroless/cc-debian13:nonroot
ARG PACKER_VERSION
ENV PACKER_VERSION=${PACKER_VERSION}
COPY --from=build /out/packing-worker /usr/local/bin/packing-worker
COPY --from=engine /out/packer /usr/local/bin/packer
ENTRYPOINT ["/usr/local/bin/packing-worker"]
