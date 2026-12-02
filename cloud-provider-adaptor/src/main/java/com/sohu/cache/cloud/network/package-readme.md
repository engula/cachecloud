# `com.sohu.cache.cloud.network`

Module: `cloud-provider-adaptor` · VPC and subnet persistence, sync/adoption, and async create/delete.

## Key classes
| Class | Role |
|---|---|
| `NetworkService` | Paginated DB queries, live `syncVpcs`/`syncSubnets` (adopting unknown cloud resources with `managed=0` while preserving `managed=1` on adaptor-created rows), async `createVpc`/`deleteVpc`/`createSubnet`/`deleteSubnet` via `OperationService`, and `loadSubnetsByVpc` lookup for launch validation. |
| `VpcController` | `/v1/vpcs` (`GET`, `POST /sync`, `POST` → 202, `DELETE /{id}` → 202). |
| `SubnetController` | `/v1/subnets` (`GET`, `POST /sync`, `POST` → 202, `DELETE /{id}` → 202). |
| `dao/CloudVpcDao`, `dao/CloudSubnetDao` | MyBatis DAOs backed by `mapper/CloudVpcDao.xml` and `mapper/CloudSubnetDao.xml` (`cloud_vpc`, `cloud_subnet`). |
| `entity/CloudVpc`, `entity/CloudSubnet` | Table entities matching `sql/1.0.sql`. |

## Notes
- Adopted rows (`managed=0`) cannot be deleted via the API (`409 CONFLICT`).
- Local Docker mode refuses `createVpc`/`createSubnet` (`409 CONFLICT`); operators adopt `vpc-local` and `subnet-devnet-*` via `POST /v1/vpcs/sync` and `POST /v1/subnets/sync`.
