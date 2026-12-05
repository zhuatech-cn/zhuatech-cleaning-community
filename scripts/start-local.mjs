// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import { spawn } from "node:child_process";
import { randomBytes } from "node:crypto";
import {
  copyFileSync,
  existsSync,
  mkdirSync,
  readFileSync,
  writeFileSync,
} from "node:fs";
import { fileURLToPath } from "node:url";
import { join } from "node:path";

const root = fileURLToPath(new URL("../", import.meta.url));
const demo = process.argv.includes("--demo");
const work = join(root, "var", demo ? "demo" : "local");
mkdirSync(work, { recursive: true, mode: 0o700 });
const file = join(work, "credentials.json");
if (!existsSync(file)) {
  const password = () => randomBytes(18).toString("base64url");
  const data = demo
    ? Object.fromEntries(
        ["admin", "dispatch", "worker", "customer", "finance"].map((key) => [
          key,
          password(),
        ]),
      )
    : { admin: password() };
  writeFileSync(file, JSON.stringify(data, null, 2) + "\n", {
    mode: 0o600,
    flag: "wx",
  });
}
const users = JSON.parse(readFileSync(file, "utf8"));
const target = join(root, "backend", "target", "cleaning.jar");
if (!existsSync(target))
  throw new Error("先构建前端，再执行后端 Maven package");
const jar = join(work, "runtime-" + process.pid + ".jar");
copyFileSync(target, jar);
const port = process.env.PORT || "18961";
if (!/^\d{2,5}$/.test(port)) throw Error("端口无效");
const java = process.env.JAVA_HOME
  ? join(process.env.JAVA_HOME, "bin", "java")
  : "java";
const child = spawn(java, ["-jar", jar], {
  cwd: root,
  stdio: "inherit",
  env: {
    ...process.env,
    BIND_ADDRESS: "127.0.0.1",
    PORT: port,
    LOCAL_DATABASE_ALLOWED: "true",
    DB_URL:
      "jdbc:h2:file:" +
      join(work, "cleaning") +
      ";MODE=MySQL;DATABASE_TO_LOWER=TRUE",
    DB_USER: "sa",
    DB_PASSWORD: "",
    CLEANING_ADMIN_PASSWORD: users.admin,
  },
});
child.on("exit", (code) => {
  process.exitCode = code || 0;
});
child.on("error", (e) => {
  console.error(e.message);
  process.exitCode = 1;
});
for (const signal of ["SIGTERM", "SIGINT"])
  process.on(signal, () => child.kill(signal));
console.log(
  (demo ? "隔离演示" : "空库本地") +
    "：http://127.0.0.1:" +
    port +
    "；凭据文件：" +
    file,
);
