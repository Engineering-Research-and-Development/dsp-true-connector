#!/usr/bin/env bash
# Generate one self-signed DCP signing key in a PKCS#12 keystore.
# The certificate is only a key container; it is not a TLS certificate or CA-issued credential.

set -euo pipefail
umask 077

usage() {
    echo "Usage: DCP_KEYSTORE_PASSWORD=... $0 <participant-context-id> <keystore-path> <alias-prefix>" >&2
    echo "Example: DCP_KEYSTORE_PASSWORD=... $0 tenant-a /secure/dcp/connector-signing.p12 dsptrueconnector" >&2
    exit 2
}

if [[ $# -ne 3 ]]; then
    usage
fi

participant_context_id=$1
keystore_path=$2
alias_prefix=$3
if [[ -z "$participant_context_id" || -z "$keystore_path" || -z "$alias_prefix" ]]; then
    usage
fi

: "${DCP_KEYSTORE_PASSWORD:?Set DCP_KEYSTORE_PASSWORD from a secret store before running this script}"

if ! command -v keytool >/dev/null 2>&1; then
    echo "ERROR: keytool was not found; install a Java JDK." >&2
    exit 1
fi

alias_suffix=$(printf '%s' "$participant_context_id" | od -An -v -tx1 | tr -d '[:space:]')
key_alias="${alias_prefix}-${alias_suffix}"
keystore_directory=$(dirname "$keystore_path")
mkdir -p "$keystore_directory"

if keytool -list -keystore "$keystore_path" -storetype PKCS12 \
        -storepass:env DCP_KEYSTORE_PASSWORD -alias "$key_alias" >/dev/null 2>&1; then
    echo "ERROR: alias '$key_alias' already exists in '$keystore_path'; refusing to replace it." >&2
    exit 1
fi

keytool -genkeypair \
    -alias "$key_alias" \
    -keyalg EC \
    -groupname secp256r1 \
    -sigalg SHA256withECDSA \
    -validity 3650 \
    -keystore "$keystore_path" \
    -storetype PKCS12 \
    -storepass:env DCP_KEYSTORE_PASSWORD \
    -keypass:env DCP_KEYSTORE_PASSWORD \
    -dname "CN=${participant_context_id}, OU=DCP" \
    -ext KeyUsage:critical=digitalSignature \
    -noprompt

chmod 600 "$keystore_path"
echo "Created DCP signing-key alias '$key_alias' in '$keystore_path'."
