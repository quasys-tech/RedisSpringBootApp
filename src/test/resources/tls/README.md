# Test-only TLS fixtures

These certificates exist only for the loopback TLS tests (`TlsLoopback`, `ChainOnlyTrustManagerFactoryTest`,
`RedisTlsConfigurationTest`). They are throwaway:

- `server.key` is the key of a test server certificate for `redis.test.example`, a reserved name that never
  resolves. It protects nothing and must never be used anywhere else.
- `test-ca.crt` signed `server.crt`; `other-ca.crt` is an unrelated CA used to prove that untrusted chains
  are rejected. Both CA private keys were discarded after signing.

Regenerate all four files in an empty temporary directory outside the repo, then copy only `test-ca.crt`,
`other-ca.crt`, `server.crt` and `server.key` here (never the CA keys):

```bash
openssl req -x509 -newkey rsa:2048 -nodes -keyout test-ca.key -out test-ca.crt -days 36500 -subj "/CN=Quasys Demo Test CA (test only)" -addext "basicConstraints=critical,CA:TRUE" -addext "keyUsage=critical,keyCertSign,cRLSign"
openssl req -x509 -newkey rsa:2048 -nodes -keyout other-ca.key -out other-ca.crt -days 36500 -subj "/CN=Other Test CA (test only)" -addext "basicConstraints=critical,CA:TRUE" -addext "keyUsage=critical,keyCertSign,cRLSign"
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out server.key
openssl req -new -key server.key -subj "/CN=redis.test.example" -out server.csr
printf "subjectAltName=DNS:redis.test.example\nextendedKeyUsage=serverAuth\nkeyUsage=critical,digitalSignature,keyEncipherment\n" > server.ext
openssl x509 -req -in server.csr -CA test-ca.crt -CAkey test-ca.key -CAcreateserial -days 36500 -sha256 -extfile server.ext -out server.crt
openssl verify -CAfile test-ca.crt server.crt
```
