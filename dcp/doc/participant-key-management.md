# DCP Participant Signing-Key Operations

This guide covers the DCP signing keys used for Self-Issued ID Tokens, Verifiable Credentials, and the participant DID
documents that publish their verification keys. It does not cover TLS certificates.

## Keep DCP keys separate from TLS PKI

DCP signing keys are P-256 EC key pairs stored in PKCS#12. The self-signed certificate in the PKCS#12 entry is only a
container for the key pair: DCP verifiers trust the public JWK in the participant's DID document, not a certificate
chain. Never use a TLS private key, the TLS root/intermediate CA, or a CA-signed server certificate as a DCP signing
key.

The scripts `doc/certificate/generate-certificates.sh`, `generate-dcp-issuer.sh`, and their Windows counterparts
create CA-signed TLS/server certificates. Do not use those generated key entries for DCP signing. For optional
offline tenant-key provisioning, use the dedicated `doc/certificate/generate-dcp-participant-key.sh` or
`generate-dcp-participant-key.cmd`; they reuse the repository's `keytool` EC-key-generation pattern but do not
create a CSR, contact a CA, or export a PEM private key.

## Connector directory layout

Connector path mode stores tenant keys as distinct aliases in the DCP keystore configured by
`dcp.keystore.path`. A tenant does not get a separate keystore file by default.

```text
/srv/true-connector/secrets/
├── dcp/
│   ├── connector-signing.p12      # DCP-only; active and retired key entries per tenant
│   └── connector-signing.p12.lock # runtime lock file, created beside the keystore
└── tls/
    └── connector-tls.p12      # TLS-only; never used for DCP signing
```

Mount the DCP directory read-write on persistent storage, restrict it to the connector runtime user, and back it up
securely. The key service uses an adjacent `.lock` file and a cross-process file lock to serialize first-use
provisioning and rotation for replicas that share the same keystore. Use a shared filesystem that supports
cross-process file locks, and mount the whole DCP directory so every replica sees the same lock file. The offline
provisioning script does not acquire the runtime lock; run it before enabling the tenant or while the connector is
stopped.

`dcp.key-grace-period` controls how long a retired public key remains in the DID document; do not remove a retired
private-key entry from the keystore before the grace period expires. The public key is removed from the DID document
after that period, but the retired keystore entry is not automatically deleted.

For multiple connector replicas, every instance must use the same persistent DCP keystore and MongoDB `key_metadata`
records. The runtime lock serializes file updates across cooperating instances; do not mount separate local copies
of the signing keystore.

## Configure connector path mode

Set the DCP path resolver and the location of the shared DCP keystore:

```properties
dcp.participant.resolver=path
dcp.keystore.path=/srv/true-connector/secrets/dcp/connector-signing.p12
dcp.keystore.password=${DCP_KEYSTORE_PASSWORD}
dcp.keystore.alias=dsptrueconnector
dcp.key-grace-period=PT24H
```

Store `DCP_KEYSTORE_PASSWORD` in the deployment's secret manager. Do not commit the password or a production keystore.
Keep this DCP-only keystore outside the TLS `/cert` mount.
The configured alias is the prefix used for tenant aliases. A participant context ID comes from `Tenant.id`, not
`Tenant.participantId` or the participant DID. In path mode the connector maps a context ID to its DID, for example
`tenant-a` to `did:web:<configured-host>:tenant-a`. See [connector tenant participant context](connector-tenant-participant-context.md)
for tenant creation, DID mapping, and path-mode prerequisites.

The tenant key alias is the configured alias prefix, a hyphen, and the lowercase hexadecimal UTF-8 bytes of the
participant context ID:

```text
context ID: tenant-a
base alias: dsptrueconnector
key alias:  dsptrueconnector-74656e616e742d61
```

When a tenant first uses its DCP identity, the connector creates that alias if it does not exist and records the
active alias in MongoDB under that tenant's `participantContextId`. You may instead pre-provision the entry before
enabling the tenant.

Each rotation writes a new alias based on the tenant alias plus a timestamp and random suffix. MongoDB marks the
previous alias as retired and the new one active. Both private-key entries remain in the keystore; retired public
keys are published only until the configured grace period expires.

### Optional offline key provisioning

The helper takes the participant context ID, a writable PKCS#12 path, and the same alias prefix as
`dcp.keystore.alias`. It refuses to overwrite an existing alias.

```bash
read -rsp 'DCP keystore password: ' DCP_KEYSTORE_PASSWORD
export DCP_KEYSTORE_PASSWORD
printf '\n'
./doc/certificate/generate-dcp-participant-key.sh \
  tenant-a \
  /srv/true-connector/secrets/dcp/connector-signing.p12 \
  dsptrueconnector
```

On Windows, set `DCP_KEYSTORE_PASSWORD` in the process environment and run:

```bat
doc\certificate\generate-dcp-participant-key.cmd tenant-a C:\secure\dcp\connector-signing.p12 dsptrueconnector
```

The script creates a P-256 self-signed key entry only. It does not initialize MongoDB metadata; the connector
registers the pre-existing alias for the participant on first use. If you skip offline provisioning, the connector
generates the same alias on first use.

## Rotate a connector tenant key

Send `POST /api/key/rotate` with an admin credential bound to the tenant whose key is being rotated. The connector
resolves the caller's tenant context and authorizes rotation for that participant; an admin cannot use this endpoint
to rotate another tenant's key.

After rotation:

1. The new key becomes the tenant's active signing key.
2. The old public key remains in that tenant's DID document for `dcp.key-grace-period`.
3. Other tenants' aliases, metadata, signing keys, and DID documents remain unchanged.

For a path-routed tenant, inspect its DID document at `/<tenantId>/did.json`. The active verification method should
change after rotation, while the previous method remains published until the grace period elapses. DCP key material
is managed separately from the TLS root and intermediate CA.

The DCP v1.0.1 key-rotation guidance requires retaining the old verification method through the validity of
credentials signed by that key. Set the grace period to cover the longest applicable credential validity and
verification/cache propagation window; the default `PT24H` is not suitable for every credential lifetime.

## Standalone Issuer

The standalone `dcp-issuer` is a single-participant application. Its configured `dcp.participant.id`, DID, keystore,
and `dcp.keystore.alias` describe its one Issuer identity. It does not select an Issuer participant from the request
path, Holder DID, or credential request.

```properties
dcp.participant.resolver=fixed
dcp.participant.id=Engineering-Issuer
dcp.keystore.path=/srv/dcp-issuer/secrets/issuer-signing.p12
dcp.keystore.password=${DCP_KEYSTORE_PASSWORD}
dcp.keystore.alias=issuer
dcp.key-grace-period=PT24H
```

Rotate this identity through `POST /api/issuer/key/rotate` using a principal with `DCP_ISSUER_ADMIN`. Separate
standalone Issuer identities require separate deployments and keystores. On upgrade, if this Issuer previously stored
its key metadata under the legacy `default` context ID, the default provider re-keys the active alias and recently
retired aliases to the configured Issuer context before using them.

The sample Issuer configuration uses `classpath:eckey-issuer.p12` as a read-only initial source. Rotation writes a
filesystem overlay named `eckey-issuer.p12` under the application's working directory and prefers it on subsequent
reads. In the supplied Issuer image the working directory is `/home/nobody` and the process runs as UID `65534`;
mount `/home/nobody/eckey-issuer.p12` read-write on persistent storage, or configure an explicit persistent path as
shown above. Ensure the mounted file is writable by the runtime UID.

## Backup and recovery

Back up the DCP keystore and the matching MongoDB `key_metadata` data together. The keystore contains private keys;
MongoDB records which alias is active and which retired aliases are still in the grace period. Restoring one without
the other can make the DID document advertise a missing key or select a key that is not present in the keystore.
