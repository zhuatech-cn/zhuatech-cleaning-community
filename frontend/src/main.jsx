// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
// 商业授权或定制开发请微信添加微信号zhuatech或zhuatech2进行咨询。
import React, { useEffect, useRef, useState } from "react";
import { createRoot } from "react-dom/client";
import {
  Breadcrumb,
  Button,
  ConfigProvider,
  Form,
  Icon,
  Input,
  Message,
  Nav,
} from "@alifd/next";
import zhCN from "@alifd/next/es/locale/zh-cn";
import "./vendor/aliyun-wind.css";
import "./style.css";
import "./interaction.css";
import { api, useQuery } from "./api.js";
import {
  Day,
  Grid,
  Heading,
  money,
  Result,
  roles,
  states,
  Status,
  Text,
  today,
} from "./common.jsx";
import Orders from "./Orders.jsx";
import DispatchQueue from "./DispatchQueue.jsx";
import DispatchFollowup from "./DispatchFollowup.jsx";
import FeedbackQueue from "./FeedbackQueue.jsx";
import { dispatchAlerts } from "./serviceDesk.js";
import { validCalendarDay } from "./shiftDates.js";
import { Addresses, Audit, Profile, Settings, Shifts } from "./Management.jsx";

const nav = [
  ["dashboard", "运营工作台", ["ADMIN", "DISPATCH", "FINANCE"]],
  ["orders", "预约订单", ["ADMIN", "DISPATCH"]],
  ["dispatch-queue", "待派队列", ["ADMIN", "DISPATCH"]],
  ["service-feedback","服务回访",["ADMIN","DISPATCH"]],
  ["dispatch-followup", "派工跟进", ["ADMIN", "DISPATCH"]],
  ["schedule", "派工日程", ["ADMIN", "DISPATCH"]],
  ["settlement", "收款台账", ["FINANCE"]],
  ["mine", "我的预约", ["CUSTOMER"]],
  ["tasks", "我的任务", ["WORKER"]],
  ["shifts", "人员排班", ["ADMIN", "DISPATCH"]],
  ["my-shifts", "我的班次", ["WORKER"]],
  ["addresses", "服务地址", ["CUSTOMER"]],
  ["settings", "基础资料", ["ADMIN"]],
  ["audit", "操作审计", ["ADMIN"]],
  ["profile", "个人信息", Object.keys(roles)],
];
const route = () => location.hash.slice(1);
function Login({ onLogin }) {
  const [username, setName] = useState(""),
    [password, setPassword] = useState(""),
    [busy, setBusy] = useState(false),
    [error, setError] = useState("");
  const guard = useRef(false);
  async function submit(event) {
    event?.preventDefault();
    if (guard.current) return;
    guard.current = true;
    setBusy(true);
    setError("");
    try {
      const response = await api("/login", { body: { username, password } });
      sessionStorage.setItem("cleaning-token", response.token);
      onLogin(response.actor);
    } catch (e) {
      setError(e.message);
    } finally {
      guard.current = false;
      setBusy(false);
    }
  }
  return (
    <div className="login-page">
      <header>
        <span className="brand">知华科技</span>
        <span>保洁服务控制台</span>
      </header>
      <main className="login-content">
        <section>
          <h1>保洁预约与派工</h1>
          <p>保洁服务 · 预约调度 · 履约验收</p>
        </section>
        <Form
          field={false}
          className="login-form"
          labelAlign="top"
          onSubmit={submit}
        >
          <h2>登录</h2>
          {error && <Message type="error" title={error} />}
          <Form.Item label="账号" required>
            <Text
              name="账号"
              value={username}
              onChange={setName}
              autoComplete="username"
            />
          </Form.Item>
          <Form.Item label="密码" required>
            <Input.Password
              aria-label="密码"
              value={password}
              onChange={setPassword}
              autoComplete="current-password"
            />
          </Form.Item>
          <Button type="primary" htmlType="submit" loading={busy}>
            登录
          </Button>
        </Form>
      </main>
      <footer>
        上海如静知华信息科技有限公司 ·{" "}
        <a href="https://www.zhuatech.cn/">知华科技</a>
      </footer>
    </div>
  );
}
function DispatchAttention() {
  const [rev,refresh]=useState(0);
  const value=useQuery("/dispatch-attention",rev,30000);
  return <section className="dispatch-attention" aria-label="现场异常与回访待办">
    <div className="work-band"><strong>现场异常与回访待办</strong>
      <span>{value.data ? "更新于 "+value.data.asOf.replace("T"," ") : "全部预约日期"}</span>
      <Button text type="primary" onClick={()=>refresh(n=>n+1)}>刷新待办</Button></div>
    <Result value={value} retry={()=>refresh(n=>n+1)}>{data=><div className="attention-links">
      {dispatchAlerts.map(([stage,timing,label])=><Button key={stage} text type="primary"
        aria-label={label+"，"+data.counts[stage]+" 单，查看清单"}
        onClick={()=>{location.hash="dispatch-followup?"+new URLSearchParams({stage,timing});}}>
        {label} <strong>{data.counts[stage]}</strong></Button>)}
      <Button text type="primary" aria-label={"待提醒验收，"+data.reviewDue+" 单，查看清单"}
        onClick={()=>{location.hash="orders?state=REVIEW_DUE";}}>待提醒验收 <strong>{data.reviewDue}</strong></Button>
      <Button text type="primary" aria-label={"到场变更待核实，"+data.onsitePending+" 单，查看清单"}
        onClick={()=>{location.hash="orders?state=ONSITE_PENDING";}}>到场变更待核实 <strong>{data.onsitePending}</strong></Button>
      <Button text type="primary" aria-label={"客户反馈待联系，"+data.feedbackDue+" 单，查看清单"}
        onClick={()=>{location.hash="service-feedback";}}>客户反馈待联系 <strong>{data.feedbackDue}</strong></Button>
    </div>}</Result>
  </section>;
}
function Dashboard({ actor, params }) {
  const [from, setFrom] = useState(params.get("from") ?? today()),
    [to, setTo] = useState(params.get("to") ?? today()),
    [query] = useState({ from, to }),
    [rev, refresh] = useState(0);
  const summary = useQuery("/summary?" + new URLSearchParams(query), rev);
  function showOrders(state = "") {
    const dest = actor.role === "FINANCE" ? "settlement" : "orders";
    location.hash = dest + "?" + new URLSearchParams({ ...query, state });
  }
  return (
    <>
      <Heading title="运营工作台">
        {actor.role !== "FINANCE" && <Button onClick={() => {location.hash = "dispatch-queue";}}>待派队列</Button>}
        {actor.role !== "FINANCE" && <Button onClick={() => {location.hash = "dispatch-followup";}}>派工跟进</Button>}
        <Button
          type="primary"
          disabled={!summary.data}
          onClick={() => showOrders()}
        >
          {actor.role === "FINANCE" ? "查看收款台账" : "查看预约订单"}
        </Button>
      </Heading>
      {["ADMIN","DISPATCH"].includes(actor.role) && <DispatchAttention/>}
      <div className="toolbar">
        <Day value={from} onChange={setFrom} label="起始预约日期" />
        <span>至</span>
        <Day value={to} onChange={setTo} label="截止预约日期" />
        <Button
          type="primary"
          onClick={() => {
            const target = "dashboard?" + new URLSearchParams({ from, to });
            if (route() === target) refresh((x) => x + 1);
            else location.hash = target;
          }}
        >
          查询
        </Button>
      </div>
      <Result value={summary} retry={() => refresh((x) => x + 1)}>
        {(items) => (
          <>
            <div className="metrics">
              {[
                [
                  "预约数",
                  items
                    .filter((x) => x.state !== "CANCELLED")
                    .reduce((n, x) => n + Number(x.count), 0),
                ],
                ["已验收", items.find((x) => x.state === "DONE")?.count || 0],
                [
                  "应收余额",
                  money(items.reduce((n, x) => n + Number(x.balance_cent), 0)),
                ],
              ].map(([name, value]) => (
                <div key={name}>
                  <span>{name}</span>
                  <strong>{value}</strong>
                </div>
              ))}
            </div>
            <Grid
              rows={items.map((x) => ({ ...x, id: x.state }))}
              columns={[
                {
                  key: "state",
                  title: "预约状态",
                  cell: (v) => <Status value={v} />,
                },
                { key: "count", title: "笔数", cell: (v, i, row) => (
                  <Button text type="primary" aria-label={"查看" + states[row.state] + "明细，" + v + "笔"}
                    onClick={() => showOrders(row.state)}>{v}</Button>
                ) },
                { key: "booked_cent", title: "单据金额", cell: money },
                { key: "paid_cent", title: "累计已收", cell: money },
                { key: "balance_cent", title: "验收后待收", cell: money },
              ]}
            />
            <p className="hint">
              按预约日期和当前状态统计，不是期间现金流水。已取消单据不计入预约数。
            </p>
          </>
        )}
      </Result>
    </>
  );
}
function Console({ actor, reset }) {
  const links = nav.filter(([, , allowed]) => allowed.includes(actor.role));
  const [key, setKey] = useState(route()),
    [open, setOpen] = useState(false),
    [rev, refresh] = useState(0),
    [error, setError] = useState("");
  const [path, search = ""] = key.split("?");
  const main = links.find(([id]) => id === path) || links[0];
  const params = new URLSearchParams(search);
  const directory = useQuery("/directory", rev);
  useEffect(() => {
    const update = () => {
      setKey(route());
      setOpen(false);
      window.scrollTo(0, 0);
    };
    window.addEventListener("hashchange", update);
    return () => window.removeEventListener("hashchange", update);
  }, []);
  async function logout() {
    try {
      await api("/logout", { body: {} });
      reset();
    } catch (e) {
      setError(e.message);
    }
  }
  function render(data) {
    switch (main[0]) {
      case "dashboard":
        return <Dashboard actor={actor} params={params} />;
      case "dispatch-queue":
        return <DispatchQueue actor={actor} params={params} />;
      case "dispatch-followup":
        return <DispatchFollowup actor={actor} params={params} />;
      case "service-feedback":
        return <FeedbackQueue actor={actor}/>;
      case "orders":
      case "mine":
      case "tasks":
      case "schedule":
      case "settlement":
        return (
          <Orders
            actor={actor}
            directory={data}
            schedule={main[0] === "schedule"}
            initialDay={["schedule","tasks"].includes(main[0]) && validCalendarDay(params.get("day")) ? params.get("day") : ""}
            initialWorker={main[0]==="schedule" && data.users.some(u=>u.role_code==="WORKER" && u.id===params.get("workerId")) ? params.get("workerId") : ""}
            report={["orders", "settlement"].includes(main[0]) && params.has("from") && params.has("to")
              ? { from: params.get("from"), to: params.get("to") } : null}
            initialState={main[0]==="orders" && ["REVIEW_DUE","ONSITE_PENDING"].includes(params.get("state")) ? params.get("state") : ["orders", "settlement"].includes(main[0]) && Object.hasOwn(states, params.get("state"))
              ? params.get("state") : ""}
          />
        );
      case "settings":
        return (
          <Settings directory={data} refresh={() => refresh((x) => x + 1)} />
        );
      case "addresses":
        return <Addresses actor={actor} directory={data} />;
      case "audit":
        return <Audit />;
      case "shifts":
      case "my-shifts":
        return <Shifts key={key} actor={actor} directory={data}
          initialDay={validCalendarDay(params.get("day")) ? params.get("day") : ""}
          initialArea={data.areas.some(a => a.id === params.get("area")) ? params.get("area") : ""} />;
      default:
        return <Profile actor={actor} onLogout={reset} />;
    }
  }
  return (
    <>
      <header className="topbar">
        <Button
          text
          className="menu-toggle"
          aria-label={open ? "关闭导航" : "打开导航"}
          onClick={() => setOpen((x) => !x)}
        >
          <Icon type="list" />
        </Button>
        <a className="brand" href={"#" + links[0][0]}>
          知华科技
        </a>
        <span className="product">保洁服务控制台</span>
        <span className="edition">企业版</span>
        <i className="spacer" />
        <Button
          text
          onClick={() => {
            location.hash = "profile";
          }}
        >
          {actor.name} · {roles[actor.role]}
        </Button>
        <Button text onClick={logout}>
          退出
        </Button>
      </header>
      <aside className={"sidebar" + (open ? " open" : "")}>
        <div className="side-title">保洁服务管理</div>
        <Nav
          className="side-nav"
          embeddable
          selectedKeys={[main[0]]}
          aria-label="业务导航"
          onItemClick={(id) => {
            location.hash = id;
            setOpen(false);
          }}
        >
          {links.map(([id, name]) => (
            <Nav.Item key={id}>{name}</Nav.Item>
          ))}
        </Nav>
        <div className="side-footer">
          知华科技
          <br />
          www.zhuatech.cn
        </div>
      </aside>
      <main className="workspace">
        <Breadcrumb className="breadcrumb" aria-label="当前位置">
          <Breadcrumb.Item link={"#" + links[0][0]}>服务控制台</Breadcrumb.Item>
          <Breadcrumb.Item>{main[1]}</Breadcrumb.Item>
        </Breadcrumb>
        {error && <Message type="error" title={error} />}
        <Result value={directory} retry={() => refresh((x) => x + 1)}>
          {(data) => <div key={key}>{render(data)}</div>}
        </Result>
        <footer>
          上海如静知华信息科技有限公司 ·{" "}
          <a href="https://www.zhuatech.cn/">知华科技</a>
        </footer>
      </main>
    </>
  );
}
function App() {
  const [actor, setActor] = useState(null),
    [loading, setLoading] = useState(
      !!sessionStorage.getItem("cleaning-token"),
    );
  function reset() {
    sessionStorage.removeItem("cleaning-token");
    setActor(null);
    setLoading(false);
  }
  useEffect(() => {
    window.addEventListener("cleaning-session-ended", reset);
    if (sessionStorage.getItem("cleaning-token"))
      api("/me")
        .then(setActor)
        .catch(reset)
        .finally(() => setLoading(false));
    return () => window.removeEventListener("cleaning-session-ended", reset);
  }, []);
  return (
    <ConfigProvider locale={zhCN}>
      {loading ? (
        <p className="loading">正在读取会话…</p>
      ) : actor ? (
        <Console actor={actor} reset={reset} />
      ) : (
        <Login onLogin={setActor} />
      )}
    </ConfigProvider>
  );
}
createRoot(document.getElementById("root")).render(<App />);
