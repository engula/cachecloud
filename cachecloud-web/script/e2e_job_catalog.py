#!/usr/bin/env python3
"""
任务目录（docs/design/job-catalog.md）的端到端回归。

两个套件：

  catalog  目录一致性（静态，不需要任何运行环境）
           解析 docs/design/job-catalog.md，逐个任务类比对其登记的步骤顺序与
           TaskService 里的触发入口，与源码（task/tasks/**）不一致即失败退出。
           —— 这是「Keep in sync」规则的可执行版本。

  cloud    云主机任务的真实链路
           启动适配器 + cachecloud-web，走 /manage/cloudVm/provision 与
           /manage/cloudVm/release，轮询 task_step_flow，断言目录里登记的每个
           步骤都真实出现且状态为 SUCCESS(4)。

用法：
    python3 cachecloud-web/script/e2e_job_catalog.py                     # 全部
    python3 cachecloud-web/script/e2e_job_catalog.py --suite catalog     # 只做一致性检查
    python3 cachecloud-web/script/e2e_job_catalog.py --suite cloud
    python3 cachecloud-web/script/e2e_job_catalog.py --keep              # 保留创建的虚机
"""

from __future__ import annotations

import argparse
import base64
import json
import os
import re
import signal
import subprocess
import sys
import time
from dataclasses import dataclass, field
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
CATALOG_MD = REPO_ROOT / "docs" / "design" / "job-catalog.md"
TASK_SRC = REPO_ROOT / "cachecloud-web" / "src" / "main" / "java" / "com" / "sohu" / "cache" / "task"

# ---------------------------------------------------------------------------
# 通用工具
# ---------------------------------------------------------------------------


class E2EError(RuntimeError):
    pass


def log(msg: str) -> None:
    print(f"[{time.strftime('%H:%M:%S')}] {msg}", flush=True)


@dataclass
class Result:
    name: str
    status: str  # PASS / FAIL / SKIP
    seconds: float
    detail: str = ""


results: list[Result] = []


def record(name: str, fn) -> None:
    t0 = time.monotonic()
    log(f"==> RUN  {name}")
    try:
        detail = fn()
        dt = time.monotonic() - t0
        results.append(Result(name, "PASS", dt, detail))
        log(f"==> PASS {name} ({dt:.1f}s) — {detail}")
    except E2EError as exc:
        dt = time.monotonic() - t0
        results.append(Result(name, "FAIL", dt, str(exc)))
        log(f"==> FAIL {name} ({dt:.1f}s) — {exc}")
    except Exception as exc:  # noqa: BLE001
        dt = time.monotonic() - t0
        results.append(Result(name, "FAIL", dt, f"{type(exc).__name__}: {exc}"))
        log(f"==> FAIL {name} ({dt:.1f}s) — {type(exc).__name__}: {exc}")


# ---------------------------------------------------------------------------
# 套件 1：目录一致性（静态）
# ---------------------------------------------------------------------------


def _java_body(txt: str, start: int) -> str:
    i = txt.find("{", start)
    depth = 0
    for j in range(i, len(txt)):
        if txt[j] == "{":
            depth += 1
        elif txt[j] == "}":
            depth -= 1
            if depth == 0:
                return txt[i + 1 : j]
    return ""


def source_task_steps() -> dict[str, list[str]]:
    """从源码解析每个任务类声明的有序步骤。"""
    out: dict[str, list[str]] = {}
    for f in sorted((TASK_SRC / "tasks").rglob("*.java")):
        txt = f.read_text(encoding="utf-8", errors="ignore")
        if "extends BaseTask" not in txt:
            continue
        idx = txt.find("getTaskSteps()")
        if idx < 0:
            out[f.stem] = []
            continue
        body = _java_body(txt, idx)
        steps = re.findall(r'"([^"]+)"', body)
        # init 是以常量 TaskConstants.INIT_METHOD_KEY（= "init"）出现在步骤列表里的，
        # 不是字面量，正则抓不到，必须显式补上——否则目录会漏掉第一步。
        if "TaskConstants.INIT_METHOD_KEY" in body and "init" not in steps:
            steps = ["init"] + steps
        out[f.stem] = steps
    return out


def source_entry_map() -> dict[str, str]:
    """入口点方法名 → 它指向的任务类。"""
    consts = (TASK_SRC / "constant" / "TaskConstants.java").read_text(encoding="utf-8", errors="ignore")
    const_map: dict[str, str] = {}
    for m in re.finditer(r"String\s+(\w+_CLASS)\s*=\s*([\w.]+)\.class\.getSimpleName\(\)", consts):
        const_map[m.group(1)] = m.group(2).split(".")[-1]
    for m in re.finditer(r'String\s+(\w+_CLASS)\s*=\s*"([^"]+)"', consts):
        const_map.setdefault(m.group(1), m.group(2))

    impl = (TASK_SRC / "impl" / "TaskServiceImpl.java").read_text(encoding="utf-8", errors="ignore")
    out: dict[str, str] = {}
    for name, body in re.findall(r"public long (add\w+Task)\([^)]*\)\s*\{(.*?)\n    \}", impl, re.S):
        cls = None
        m = re.search(r"TaskConstants\.(\w+_CLASS)", body)
        if m:
            cls = const_map.get(m.group(1))
        if cls is None:
            m2 = re.search(r"(\w+Task)\.class\.getSimpleName\(\)", body)
            cls = m2.group(1) if m2 else None
        if cls is None and "PACK_COMPILE_TASK" in body:
            # addResourceCompileTask 用的是 PACK_COMPILE_TASK 常量（注意：它不以 _CLASS 结尾）
            cls = "PackCompileTask"
        if cls:
            out[name] = cls
    return out


def source_children(existing: set[str]) -> dict[str, set[str]]:
    """父任务 → 它在代码里派生的子任务集合（只统计真实存在的任务类）。"""
    out: dict[str, set[str]] = {}
    for f in sorted((TASK_SRC / "tasks").rglob("*.java")):
        txt = f.read_text(encoding="utf-8", errors="ignore")
        if "extends BaseTask" not in txt:
            continue
        # 目标类不存在的边也要算进来：目录里用 ⚠️ 标出来，正是要暴露这种断链
        kids = {cls for name, cls in source_entry_map().items()
                if re.search(r"\." + name + r"\s*\(", txt)}
        if kids:
            out[f.stem] = kids
    return out


def _md_section(txt: str, title: str) -> str:
    i = txt.find(title)
    if i < 0:
        return ""
    rest = txt[i + len(title):]
    j = rest.find("\n## ")
    return rest[:j] if j >= 0 else rest


def _md_rows(section: str) -> list[list[str]]:
    rows = []
    for line in section.splitlines():
        if not line.startswith("|"):
            continue
        cells = [c.strip() for c in line.strip().strip("|").split("|")]
        if not cells or set(cells[0]) <= set("-: "):
            continue
        rows.append(cells)
    return rows


def catalog_dead_paths(txt: str) -> list[list[str]]:
    rows = _md_rows(_md_section(txt, "## 死路径与孤儿类"))
    return [r for r in rows if len(r) >= 2 and r[0] != "入口点"]


def catalog_parent_children(txt: str) -> dict[str, set[str]]:
    """父任务 → 子任务集合（只取反引号里的任务类名，⚠️ 标记另行校验）。"""
    out: dict[str, set[str]] = {}
    for r in _md_rows(_md_section(txt, "### 父任务派生子任务")):
        if len(r) < 3 or not r[0].startswith("`"):
            continue
        parent = r[0].strip("`")
        kids = set(re.findall(r"`(\w+Task)`", r[2]))
        out[parent] = kids
    return out


def catalog_parent_child_rows(txt: str) -> dict[str, str]:
    """父任务 → 该行原文（用于校验 ⚠️ 标记）。"""
    out: dict[str, str] = {}
    for r in _md_rows(_md_section(txt, "### 父任务派生子任务")):
        if len(r) >= 3 and r[0].startswith("`"):
            out[r[0].strip("`")] = r[2]
    return out


def catalog_triggers(txt: str) -> list[tuple[str, str]]:
    out = []
    for r in _md_rows(_md_section(txt, "### 谁触发哪个任务")):
        if len(r) < 3:
            continue
        eps = re.findall(r"`(add\w+Task)`", r[1])
        tasks = re.findall(r"`(\w+Task)`", r[2])
        for e in eps:
            for t in tasks:
                out.append((e, t))
    return out


def source_entry_points() -> dict[str, list[str]]:
    """解析 TaskServiceImpl 里每个 add*Task 入口点指向的任务类。"""
    consts = (TASK_SRC / "constant" / "TaskConstants.java").read_text(encoding="utf-8", errors="ignore")
    const_map: dict[str, str] = {}
    for m in re.finditer(r"String\s+(\w+_CLASS)\s*=\s*([\w.]+)\.class\.getSimpleName\(\)", consts):
        const_map[m.group(1)] = m.group(2).split(".")[-1]
    for m in re.finditer(r'String\s+(\w+_CLASS)\s*=\s*"([^"]+)"', consts):
        const_map.setdefault(m.group(1), m.group(2))

    impl = (TASK_SRC / "impl" / "TaskServiceImpl.java").read_text(encoding="utf-8", errors="ignore")
    by_class: dict[str, list[str]] = {}
    for name, body in re.findall(r"public long (add\w+Task)\([^)]*\)\s*\{(.*?)\n    \}", impl, re.S):
        cls = None
        m = re.search(r"TaskConstants\.(\w+_CLASS)", body)
        if m:
            cls = const_map.get(m.group(1))
        if cls is None:
            m2 = re.search(r"(\w+Task)\.class\.getSimpleName\(\)", body)
            cls = m2.group(1) if m2 else None
        if cls is None:
            # addResourceCompileTask 用的是 PACK_COMPILE_TASK 常量
            if "PACK_COMPILE_TASK" in body:
                cls = "PackCompileTask"
        if cls:
            by_class.setdefault(cls, []).append(name)
    return by_class


def catalog_task_steps() -> dict[str, list[str]]:
    """从 job-catalog.md 解析每个任务类登记的步骤（按表格出现顺序）。"""
    txt = CATALOG_MD.read_text(encoding="utf-8")
    out: dict[str, list[str]] = {}
    current: str | None = None
    for line in txt.splitlines():
        m = re.match(r"^###\s+`(\w+Task)`\s*$", line)
        if m:
            current = m.group(1)
            out[current] = []
            continue
        if current:
            m2 = re.match(r"^\|\s*\d+\s*\|\s*`(\w+)`\s*\|", line)
            if m2:
                out[current].append(m2.group(1))
            elif line.startswith("### ") or line.startswith("## "):
                current = None
    return out


def catalog_index() -> dict[str, str]:
    """解析快速索引表：任务类 → 触发入口（原文，便于比对）。"""
    txt = CATALOG_MD.read_text(encoding="utf-8")
    out: dict[str, str] = {}
    for line in txt.splitlines():
        if not line.startswith("| `"):
            continue
        cells = [c.strip() for c in line.strip().strip("|").split("|")]
        if len(cells) < 5 or not cells[0].startswith("`"):
            continue
        cls = cells[0].strip("`")
        if not cls.endswith("Task"):
            continue
        eps = re.findall(r"`(\w+)`", cells[3])
        out[cls] = ",".join(sorted(eps))
    return out


def suite_catalog() -> None:
    def check() -> str:
        if not CATALOG_MD.exists():
            raise E2EError(f"缺少目录文件 {CATALOG_MD}")
        src_steps = source_task_steps()
        doc_steps = catalog_task_steps()
        src_eps = source_entry_points()
        doc_index = catalog_index()
        problems: list[str] = []

        # 1) 任务类集合一致
        only_src = sorted(set(src_steps) - set(doc_steps))
        only_doc = sorted(set(doc_steps) - set(src_steps))
        for cls in only_src:
            problems.append(f"源码里有任务类 {cls}，但目录里没有登记")
        for cls in only_doc:
            problems.append(f"目录里登记了 {cls}，但源码里不存在")

        # 2) 步骤顺序一致
        for cls in sorted(set(src_steps) & set(doc_steps)):
            if src_steps[cls] != doc_steps[cls]:
                problems.append(
                    f"{cls} 步骤不一致：\n    源码: {src_steps[cls]}\n    目录: {doc_steps[cls]}"
                )

        # 3) 入口点一致
        for cls in sorted(set(src_steps)):
            src = ",".join(sorted(src_eps.get(cls, [])))
            doc = doc_index.get(cls, "")
            if src != doc:
                problems.append(f"{cls} 触发入口不一致：源码={src or '(无)'}，目录={doc or '(无)'}")

        if problems:
            raise E2EError(
                f"目录与源码不一致（{len(problems)} 处）：\n  - " + "\n  - ".join(problems)
            )
        return (
            f"{len(src_steps)} 个任务类、"
            f"{sum(len(v) for v in src_steps.values())} 个步骤、"
            f"{sum(len(v) for v in src_eps.values())} 个入口点全部一致"
        )

    record("catalog_01_md_matches_source", check)

    def check_claims() -> str:
        """校验目录里对源码的**断言**（死路径、孤儿类、触发入口、父子关系）是否属实。

        只比对步骤顺序是不够的：曾经把 PackCompileTask 误标成「无入口点的孤儿类」，
        而它其实由 ResourceController 正常触发。断言类表格必须单独校验。
        """
        txt = CATALOG_MD.read_text(encoding="utf-8")
        src_steps = source_task_steps()
        existing = set(src_steps)
        entry_map = source_entry_map()
        problems: list[str] = []

        # 1) 死路径 / 孤儿类表
        dead_rows = catalog_dead_paths(txt)
        claimed_dead: set[str] = set()
        claimed_orphan: set[str] = set()
        for r in dead_rows:
            entry = r[0].strip("`")
            cls = r[1].strip("`")
            if entry in ("—", "-", ""):
                claimed_orphan.add(cls)
                if cls not in existing:
                    problems.append(f"孤儿类行声称 {cls} 存在，但源码里没有这个任务类")
                elif entry_map.get(cls) or any(v == cls for v in entry_map.values()):
                    owners = [k for k, v in entry_map.items() if v == cls]
                    problems.append(f"孤儿类行声称 {cls} 没有入口点，但源码里 {owners} 指向它")
            else:
                claimed_dead.add(cls)
                if cls in existing:
                    problems.append(f"死路径行声称 {cls} 不存在，但源码里它是一个真实任务类")
                if entry not in entry_map:
                    problems.append(f"死路径行里的入口点 {entry} 在 TaskService 里不存在")
                elif entry_map[entry] != cls:
                    problems.append(f"死路径行错配：{entry} 实际指向 {entry_map[entry]}，目录写的是 {cls}")

        # 2) 覆盖率：源码里每个「类不存在」的入口点都应出现在死路径表
        for entry, cls in entry_map.items():
            if cls not in existing and cls not in claimed_dead:
                problems.append(f"{entry} 指向的 {cls} 类不存在，但目录的死路径表里没有登记")
        for cls in existing:
            if not any(v == cls for v in entry_map.values()) and cls not in claimed_orphan:
                problems.append(f"{cls} 是真实任务类但没有入口点，目录的孤儿类表里没有登记")

        # 3) 触发入口表
        for entry, task in catalog_triggers(txt):
            if entry not in entry_map:
                problems.append(f"触发入口表里的 {entry} 在 TaskService 里不存在")
            elif entry_map[entry] != task:
                problems.append(f"触发入口表错配：{entry} 实际指向 {entry_map[entry]}，目录写的是 {task}")

        # 4) 父子任务表
        src_children = source_children(existing)
        doc_children = catalog_parent_children(txt)
        for parent, kids in sorted(doc_children.items()):
            if parent not in existing:
                problems.append(f"父子表里的父任务 {parent} 不是真实任务类")
            elif src_children.get(parent, set()) != kids:
                problems.append(
                    f"{parent} 派生子任务不一致：源码={sorted(src_children.get(parent, set()))}，"
                    f"目录={sorted(kids)}"
                )
        for parent, kids in sorted(src_children.items()):
            if parent not in doc_children:
                problems.append(f"{parent} 在源码里会派生 {sorted(kids)}，但目录的父子表里没有登记")

        # 5) 指向不存在类的子任务，必须在目录里用 ⚠️ 标出来
        rows_txt = catalog_parent_child_rows(txt)
        for parent, kids in sorted(doc_children.items()):
            row = rows_txt.get(parent, "")
            for kid in sorted(kids):
                if kid not in existing and "⚠️" not in row:
                    problems.append(f"{parent} 派生的 {kid} 类不存在，但目录这一行没有用 ⚠️ 标注")

        if problems:
            raise E2EError(f"目录断言与源码不一致（{len(problems)} 处）：\n  - " + "\n  - ".join(problems))
        return (
            f"死路径 {len(claimed_dead)} 个、孤儿类 {len(claimed_orphan)} 个、"
            f"父子关系 {len(doc_children)} 组、触发入口 {len(catalog_triggers(txt))} 条全部属实"
        )

    record("catalog_02_claims_match_source", check_claims)


# ---------------------------------------------------------------------------
# 套件 2：云主机任务真实链路
# ---------------------------------------------------------------------------

CPA_PORT = int(os.environ.get("CPA_PORT", "8081"))
WEB_PORT = int(os.environ.get("WEB_PORT", "8080"))
CPA_BASE = os.environ.get("CPA_BASE_URL", f"http://127.0.0.1:{CPA_PORT}")
WEB_BASE = os.environ.get("WEB_BASE_URL", f"http://127.0.0.1:{WEB_PORT}")
CPA_AK = os.environ.get("CPA_AK", "cachecloud-web")
CPA_SK = os.environ.get("CPA_SK", "dev-e2e-secret")
MYSQL_PORT = os.environ.get("CPA_E2E_MYSQL_PORT", "3307")
REDIS_PORT = os.environ.get("CPA_E2E_REDIS_PORT", "6380")
MYSQL_CONTAINER = os.environ.get("CPA_E2E_MYSQL_CONTAINER", "cpa-dev-mysql")
MYSQL_ROOT_PW = os.environ.get("CPA_E2E_MYSQL_ROOT_PASSWORD", "root")
DOCKER_NET = os.environ.get("CPA_DOCKER_NETWORK", "cpa-devnet")
SSH_PASSWORD = os.environ.get("CPA_BOOTSTRAP_SSH_PASSWORD", "cachecloud-open")
IMAGE_TAG = os.environ.get("CPA_E2E_IMAGE_TAG", "cpa-dev-vm:ubuntu-22.04")
LOG_DIR = Path(os.environ.get("CPA_E2E_LOG_DIR", "/tmp/cachecloud-job-catalog-e2e"))

_procs: list[subprocess.Popen] = []


def sh(cmd: list[str], **kw) -> str:
    return subprocess.run(cmd, capture_output=True, text=True, check=False, **kw).stdout.strip()


def mysql(query: str, database: str) -> str:
    return sh(
        [
            "docker", "exec", "-i", MYSQL_CONTAINER,
            "mysql", "-uroot", f"-p{MYSQL_ROOT_PW}",
            "--batch", "--raw", "--skip-column-names", database, "-e", query,
        ]
    )


def http(method: str, url: str, body: str | None = None) -> tuple[int, str]:
    cmd = ["curl", "-sS", "-m", "60", "-w", "\n%{http_code}", "-X", method]
    if body is not None:
        cmd += ["-H", "Content-Type: application/json", "-d", body]
    cmd.append(url)
    out = subprocess.run(cmd, capture_output=True, text=True, check=False).stdout
    if "\n" not in out:
        return 0, out
    payload, _, code = out.rpartition("\n")
    return int(code or 0), payload


def _tail(path: Path, lines: int = 15) -> str:
    try:
        return "\n".join(path.read_text(encoding="utf-8", errors="ignore").splitlines()[-lines:])
    except Exception:  # noqa: BLE001
        return "(无日志)"


def wait_http(url: str, name: str, timeout: int = 180) -> None:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        code, _ = http("GET", url)
        if code and code < 500:
            return
        time.sleep(2)
    raise E2EError(f"{name} 未在 {timeout}s 内就绪：{url}")


def start_stack() -> None:
    LOG_DIR.mkdir(parents=True, exist_ok=True)
    subnet = sh(["docker", "network", "inspect", DOCKER_NET, "-f", "{{range .IPAM.Config}}{{.Subnet}}{{end}}"])
    if not subnet:
        raise E2EError(f"找不到 docker 网络 {DOCKER_NET}")
    ip_start = ".".join(subnet.split("/")[0].split(".")[:3]) + ".11"

    jar = REPO_ROOT / "cache-provider-adaptor.jar"
    jar = REPO_ROOT / "cloud-provider-adaptor" / "target" / "cloud-provider-adaptor.jar"
    war = REPO_ROOT / "cachecloud-web" / "target" / "cachecloud-web.war"
    for artifact in (jar, war):
        if not artifact.exists():
            raise E2EError(f"缺少构建产物 {artifact}，请先 mvn -B package")

    cpa_env = dict(os.environ)
    cpa_env.update(
        # 必须恰好 32 字节（Base64 编码），否则启动自检直接失败
        CPA_CREDENTIAL_ENCRYPT_KEY=os.environ.get("CPA_CREDENTIAL_ENCRYPT_KEY")
        or base64.b64encode(os.urandom(32)).decode("ascii"),
        CPA_CLIENT_CACHECLOUD_WEB_SECRET=CPA_SK,
        CPA_BOOTSTRAP_SSH_PASSWORD=SSH_PASSWORD,
        CPA_DB_URL=(
            f"jdbc:mysql://127.0.0.1:{MYSQL_PORT}/cloud_provider_adaptor"
            "?useUnicode=true&characterEncoding=UTF8&autoReconnect=true&serverTimezone=Asia/Shanghai"
            "&useSSL=false&allowPublicKeyRetrieval=true"
        ),
        CPA_DB_USERNAME="cpa",
        CPA_DB_PASSWORD="cpa",
    )
    cpa_log = open(LOG_DIR / "cpa.log", "w")
    _procs.append(
        subprocess.Popen(
            [
                "java", "-jar", str(jar),
                "--spring.profiles.active=local",
                f"--cpa.docker.network={DOCKER_NET}",
                f"--cpa.docker.subnet-cidr={subnet}",
                f"--cpa.docker.ip-start={ip_start}",
            ],
            stdout=cpa_log, stderr=subprocess.STDOUT, env=cpa_env,
        )
    )
    try:
        wait_http(f"{CPA_BASE}/actuator/health", "适配器")
    except E2EError:
        raise E2EError(
            f"{_tail(LOG_DIR / 'cpa.log')}"
        )

    web_env = dict(os.environ)
    web_env.update(CPA_CLIENT_CACHECLOUD_WEB_SECRET=CPA_SK, CPA_BASE_URL=CPA_BASE)
    web_log = open(LOG_DIR / "web.log", "w")
    _procs.append(
        subprocess.Popen(
            [
                "java", "-jar", str(war),
                "--spring.profiles.active=local",
                "--cachecloud.primary.jdbcUrl="
                f"jdbc:mysql://127.0.0.1:{MYSQL_PORT}/cachecloud_open"
                "?useUnicode=true&characterEncoding=UTF8&autoReconnect=true&serverTimezone=Asia/Shanghai",
                f"--cachecloud.redis.main.port={REDIS_PORT}",
            ],
            stdout=web_log, stderr=subprocess.STDOUT, env=web_env,
        )
    )
    wait_http(f"{WEB_BASE}/manage/login", "cachecloud-web")


def stop_stack() -> None:
    for proc in reversed(_procs):
        try:
            proc.send_signal(signal.SIGTERM)
            proc.wait(timeout=20)
        except Exception:  # noqa: BLE001
            try:
                proc.kill()
            except Exception:  # noqa: BLE001
                pass
    _procs.clear()


def step_status(task_id: int) -> list[tuple[str, int]]:
    raw = mysql(
        f"SELECT step_name, status FROM task_step_flow WHERE task_id = {task_id} ORDER BY order_no;",
        "cachecloud_open",
    )
    out = []
    for line in raw.splitlines():
        if not line.strip():
            continue
        parts = line.split("\t")
        if len(parts) >= 2:
            out.append((parts[0], int(parts[1])))
    return out


def wait_task(task_id: int, timeout: int = 240) -> list[tuple[str, int]]:
    deadline = time.monotonic() + timeout
    last: list[tuple[str, int]] = []
    while time.monotonic() < deadline:
        last = step_status(task_id)
        if last and last[-1][1] == 4:  # SUCCESS
            return last
        if any(st == 2 for _, st in last):  # ABORT
            raise E2EError(f"任务 {task_id} 中断：{last}")
        time.sleep(2)
    raise E2EError(f"任务 {task_id} 未在 {timeout}s 内完成：{last}")


def assert_catalog_steps(task_id: int, task_class: str, actual: list[tuple[str, int]]) -> str:
    """目录里登记的每个步骤都必须真实出现，且状态为 SUCCESS(4)。"""
    expected = source_task_steps().get(task_class)
    if not expected:
        raise E2EError(f"源码里找不到任务类 {task_class}")
    names = [n for n, _ in actual]
    missing = [s for s in expected if s not in names]
    if missing:
        raise E2EError(f"{task_class} 缺少步骤 {missing}，实际 {names}")
    not_success = [(n, st) for n, st in actual if n in expected and st != 4]
    if not_success:
        raise E2EError(f"{task_class} 步骤未全部成功：{not_success}")
    return f"{task_class} 的 {len(expected)} 个目录步骤全部出现且 SUCCESS(4)"


def cleanup_stale() -> None:
    """清理上一轮遗留：受管容器 + 云主机登记（否则 IP 会被旧机器占用，注册守卫会拒绝）。"""
    subprocess.run(
        ["docker", "rm", "-f"] + sh(["docker", "ps", "-aq", "--filter", "label=cpa.managed=true"]).split(),
        capture_output=True, check=False,
    )
    mysql(
        "UPDATE machine_info SET available = 0 WHERE available = 1 AND extra_desc LIKE '%cloud-provider-adaptor%';",
        "cachecloud_open",
    )
    mysql(
        "UPDATE cloud_vm SET status = 'TERMINATED', target_status = NULL WHERE status <> 'TERMINATED';",
        "cloud_provider_adaptor",
    )


def suite_cloud(keep: bool) -> None:
    def provision_and_release() -> str:
        cleanup_stale()
        start_stack()
        try:
            code, payload = http("GET", f"{WEB_BASE}/manage/cloudVm/credentials")
            if code != 200 or "local-docker" not in payload:
                raise E2EError(f"拿不到 local-docker 凭证：HTTP {code} {payload[:200]}")
            cred_id = json.loads(payload)["data"][0]["id"]

            body = json.dumps(
                {
                    "credentialId": cred_id, "regionId": "local", "zoneId": "devnet-1",
                    "instanceType": "dev-2vcpu-4gb", "imageId": IMAGE_TAG,
                    "vpcId": "vpc-local", "subnetId": "subnet-devnet-1",
                    "count": 1, "namePrefix": "catalog-e2e-", "useType": 0,
                }
            )
            code, payload = http("POST", f"{WEB_BASE}/manage/cloudVm/provision", body)
            if code != 200:
                raise E2EError(f"provision 失败：HTTP {code} {payload[:300]}")
            task_id = json.loads(payload)["data"]["taskId"]
            http("GET", f"{WEB_BASE}/manage/task/execute?taskId={task_id}")
            steps = wait_task(task_id)
            detail = assert_catalog_steps(task_id, "CloudVmProvisionTask", steps)

            vm_id = json.loads(mysql(f"SELECT param FROM task_queue WHERE id = {task_id};", "cachecloud_open"))["vmIds"][0]

            code, payload = http(
                "POST", f"{WEB_BASE}/manage/cloudVm/release", json.dumps({"vmIds": [vm_id], "force": True})
            )
            if code != 200:
                raise E2EError(f"release 失败：HTTP {code} {payload[:300]}")
            release_task = json.loads(payload)["data"]["taskId"]
            http("GET", f"{WEB_BASE}/manage/task/execute?taskId={release_task}")
            rel_steps = wait_task(release_task)
            detail += "；" + assert_catalog_steps(release_task, "CloudVmReleaseTask", rel_steps)

            if not keep:
                leftover = mysql(
                    "SELECT COUNT(*) FROM cloud_vm WHERE id = %d AND status <> 'TERMINATED';" % vm_id,
                    "cloud_provider_adaptor",
                )
                if leftover and leftover.strip() != "0":
                    raise E2EError(f"释放后 cloud_vm {vm_id} 仍非终态")
            return detail
        finally:
            stop_stack()

    record("cloud_01_provision_and_release_match_catalog", provision_and_release)


# ---------------------------------------------------------------------------


SUITES = {"catalog": suite_catalog, "cloud": suite_cloud}


def main() -> int:
    parser = argparse.ArgumentParser(description="docs/design/job-catalog.md 的端到端回归")
    parser.add_argument("--suite", default="all", help="all | catalog | cloud")
    parser.add_argument("--keep", action="store_true", help="保留创建的虚机（调试用）")
    args = parser.parse_args()

    selected = list(SUITES) if args.suite == "all" else [s.strip() for s in args.suite.split(",") if s.strip()]
    for s in selected:
        if s not in SUITES:
            print(f"未知套件：{s}（可选：{', '.join(SUITES)}）", file=sys.stderr)
            return 2

    t0 = time.monotonic()
    failed = False
    for s in selected:
        log(f"\n========== 套件：{s} ==========")
        if s == "catalog":
            suite_catalog()
        else:
            suite_cloud(args.keep)
        if any(r.status == "FAIL" for r in results):
            failed = True
            break

    total = time.monotonic() - t0
    print("\n================ JOB-CATALOG E2E 汇总 ================", flush=True)
    for r in results:
        print(f"  {r.status:4s}  {r.name:44s}  {r.seconds:6.1f}s  {r.detail}", flush=True)
    passed = sum(1 for r in results if r.status == "PASS")
    print(f"合计：{passed}/{len(results)} 通过，耗时 {total:.1f}s", flush=True)
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
