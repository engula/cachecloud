# Feature brief — m2-vm-lifecycle

- **Request:** Implement Milestone M2 (VM lifecycle on the local cloud: operations engine, poller, SSH probe, VM service/controller, power actions, sync & IP reuse, host-pool write-back & delete guard, `script/local-loop.sh`) per `docs/plans/2026-12-01-milestones.md` §4.
- **Source:** Milestones §4 (M2.1–M2.7) · Adaptor design §3.12, §3.15, §3.17, §3.18, §4.2–4.3, §5.3, §6.3, §6.5, §6.7, §7.1–7.3, §8, §12.2.
- **Size:** L   **Risk:** security-relevant: yes (SQL mappers, `request_json` whitelist, SSH key-pair fingerprint logging, host-pool delete guard, concurrency guard)   **Autonomy:** L1
- **In scope:**
  - M2.1: `CloudOperation` & `CloudVm` entities/DAOs/mappers, `OperationAction`, `OperationService`, `OperationController` (short poll).
  - M2.2: `SshProbe` (TCP port 22, mock short-circuit) and `OperationPoller` (grouped polling, batch `CREATE_VM` via `create_operation_id`, SSH probe readiness, timeout from `create_time`, throttling skip).
  - M2.3–M2.6: `VmBootstrapService`, `SshKeyPairService`, `VmService` (`create`, `estimate` stub, `page`, `get(refresh)`, `getByIp`, `sync`, `start`/`stop`/`reboot`/`delete`, `updateHostPool`), `VmController` (`/v1/vms/**`, 202 for async actions).
  - M2.7: Reusable end-to-end `cloud-provider-adaptor/script/local-loop.sh` verified against live Docker containers + MySQL.
- **Out of scope:** `cachecloud-web` integration (M3), long polling (`waitSeconds`/`DeferredResult`, M4.4), full launch rules / `LaunchSettingService` / `PriceTable` (M4.3), `NetworkGuard` strict mode (M4.5), real clouds (M5/M6).
- **Approvals:** maintainer confirmed M1 and approved M2 start (2026-12-01).
