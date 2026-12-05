// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import { useEffect, useRef, useState } from "react";

export class ApiError extends Error {
  constructor(message, status) {
    super(message);
    this.status = status;
  }
}

/** 请求失败有明确反馈；不自动重试写操作。 */
export async function api(path, { body, key, signal, token } = {}) {
  const session = token ?? sessionStorage.getItem("cleaning-token");
  const headers = { Accept: "application/json" };
  if (session) headers.Authorization = "Bearer " + session;
  if (body !== undefined) headers["Content-Type"] = "application/json";
  if (key) headers["Idempotency-Key"] = key;
  const result = await fetch("/api" + path, {
    method: body === undefined ? "GET" : "POST",
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: signal
      ? AbortSignal.any([signal, AbortSignal.timeout(20000)])
      : AbortSignal.timeout(20000),
  });
  const data = await result.json().catch(() => null);
  if (
    result.status === 401 &&
    path !== "/login" &&
    session === sessionStorage.getItem("cleaning-token")
  ) {
    sessionStorage.removeItem("cleaning-token");
    window.dispatchEvent(new Event("cleaning-session-ended"));
  }
  if (!result.ok || data == null) {
    throw new ApiError(
      data?.error ||
        (result.ok
          ? "响应未确认，请核对记录后重试"
          : "请求失败（" + result.status + "）"),
      result.status,
    );
  }
  return data;
}

/** 路由、筛选或刷新变化后撤销旧查询，避免迟到响应覆盖当前页面。 */
export function useQuery(path, revision = 0, intervalMs = 0, pausePolling = false) {
  const [value, setValue] = useState(null);
  const paused = useRef(pausePolling);
  useEffect(() => { paused.current = pausePolling; }, [pausePolling]);
  useEffect(() => {
    if (!path) return;
    const control = new AbortController();
    let busy = false;
    function load() {
      if (busy || control.signal.aborted) return;
      busy = true;
      api(path, { signal: control.signal })
      .then((data) => {
        if (!control.signal.aborted) setValue({ path, revision, data });
      })
      .catch((error) => {
        if (!control.signal.aborted)
          setValue({ path, revision, error: error.message });
      }).finally(() => { busy = false; });
    }
    load();
    if (!intervalMs) return () => control.abort();
    // 离开标签页或正在填写表单时暂停；只读刷新不触发任何业务动作。
    const poll = () => { if (!paused.current && !document.hidden) load(); };
    const timer = window.setInterval(poll, intervalMs);
    document.addEventListener("visibilitychange",poll);
    return () => {
      control.abort();
      window.clearInterval(timer);
      document.removeEventListener("visibilitychange",poll);
    };
  }, [path, revision, intervalMs]);
  if (!path) return {};
  return value?.path === path && value.revision === revision
    ? value
    : { loading: true };
}
