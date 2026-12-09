# MOVEit

MOVEit Transfer, a product with a public REST API: the files of a folder, downloaded page by page with a login whose
token expires. It serves any MOVEit Transfer server. It is tested against `MoveItSimulator`, built from the product's
public REST API reference; it has not been run against a live server lately.

`moveit-test-spec.dc` reads its user name as a setting and its password as a secret, from the files of
`local/secrets/specs`, which the stack mounts on `/secrets`. The file holds the password exactly, without a final line
break (`printf '%s' "$password" > data-collector-server/local/secrets/specs/moveIt.server.password`):

```properties
spec.moveIt.server.url=https://moveitapitest.ssb.no
spec.moveIt.server.username=
data.collector.secrets.provider=mounted
data.collector.secrets.mounted.directory=/secrets
# The password goes only to the MoveIt server
data.collector.credentials.moveIt.server.password.origins=https://moveitapitest.ssb.no
```
