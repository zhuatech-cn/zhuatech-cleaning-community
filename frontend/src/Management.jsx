// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React, { useState } from "react";
import { Button, Checkbox, Dialog, Input, List, NumberPicker, Tab } from "@alifd/next";
import ShiftWeek from "./ShiftWeek.jsx";
import ShiftCopy from "./ShiftCopy.jsx";
import ShiftCover from "./ShiftCover.jsx";
import { BlockEditor, blockLabels } from "./Availability.jsx";
import { OrderDetail } from "./Orders.jsx";
import { addDays, weekOf, gaps, durationLabel, minutes, shiftIssue } from "./shiftDates.js";
import { api, useQuery } from "./api.js";
import { AddressEditor } from "./Booking.jsx";
import {propertyVisit} from "./propertyVisit.js";
import WorkerScope from "./WorkerScope.jsx";
import {
  cents,
  dateTime,
  Day,
  Editor,
  Field,
  Grid,
  Heading,
  money,
  options,
  Pager,
  Result,
  roles,
  SelectField,
  Slot,
  Status,
  states,
  Text,
  time,
  today,
} from "./common.jsx";

const choose = (rows, field = "title") =>
  rows.map((x) => ({ value: x.id, label: x[field] }));
const tables = {
  services: {
    title: "保洁服务",
    columns: [
      { key: "title", title: "服务名称" },
      { key: "price_cent", title: "单价", cell: money },
      { key: "duration_min", title: "工时（分钟）" },
      { key: "description", title: "服务说明" },
      { key: "restricted_workers", title: "派工规则", cell:v=>Number(v)===1?"限指定人员":"不限人员" },
    ],
  },
  extras: {
    title: "加购项目",
    columns: [
      { key: "title", title: "加购名称" },
      { key: "price_cent", title: "单价", cell: money },
      { key: "duration_min", title: "增加工时（分钟）" },
      { key: "max_qty", title: "单次限购" },
    ],
  },
  areas: { title: "服务区域", columns: [{ key: "title", title: "区域名称" }] },
  users: {
    title: "人员与账号",
    columns: [
      { key: "display_name", title: "姓名" },
      { key: "username", title: "账号" },
      { key: "role_code", title: "角色", cell: (v) => roles[v] },
    ],
  },
};
export function Settings({ directory, refresh }) {
  const [scope,setScope]=useState(null);
  const [tab, setTab] = useState("services"),
    [editor, edit] = useState(null);
  const config = tables[tab];
  return (
    <>
      <Heading title="基础资料">
        <Button type="primary" onClick={() => edit({ tab, row: null })}>
          {tab === "users" ? "新建账号" : "新增" + config.title}
        </Button>
      </Heading>
      <Tab shape="pure" activeKey={tab} onChange={setTab}>
        {Object.entries(tables).map(([key, x]) => (
          <Tab.Item key={key} title={x.title}>
            {tab === key && (
              <Grid
                rows={directory[key]}
                columns={[
                  ...x.columns,
                  ...(key === "extras"
                    ? [
                        {
                          key: "service_id",
                          title: "适用服务",
                          cell: (v) =>
                            directory.services.find((s) => s.id === v)?.title ||
                            "—",
                        },
                      ]
                    : []),
                  {
                    key: "active",
                    title: "状态",
                    cell: (v) => <Status value={v ? "启用" : "停用"} />,
                  },
                  {
                    key: "id",
                    title: "操作",
                    cell: (_, i, row) => (
                      <><Button
                        text
                        type="primary"
                        onClick={() => edit({ tab, row })}
                      >
                        {key === "users"
                          ? row.active
                            ? "停用"
                            : "启用"
                          : "编辑"}
                      </Button>{key==="services" && <Button text type="primary" aria-label={"维护"+row.title+"接单范围"} onClick={()=>setScope(row)}>接单范围</Button>}</>
                    ),
                  },
                ]}
              />
            )}
          </Tab.Item>
        ))}
      </Tab>
      {scope && <WorkerScope service={scope} users={directory.users} close={()=>setScope(null)} saved={refresh}/>}
      {editor && (
        <DirectoryEditor
          {...editor}
          directory={directory}
          close={() => edit(null)}
          saved={refresh}
        />
      )}
    </>
  );
}

function DirectoryEditor({ tab, row, directory, close, saved }) {
  const [title, setTitle] = useState(row?.title || ""),
    [description, setDescription] = useState(row?.description || "");
  const [price, setPrice] = useState(
    row ? (row.price_cent / 100).toFixed(2) : "",
  );
  const [durationMin, setDuration] = useState(
    row?.duration_min ?? (tab === "services" ? 120 : 15),
  );
  const [checklist, setChecklist] = useState(row?.checklist || ""),
    [serviceId, setService] = useState(row?.service_id || "");
  const [maxQty, setMax] = useState(row?.max_qty || 1),
    [active, setActive] = useState(row ? !!row.active : true);
  const [username, setUsername] = useState(""),
    [name, setName] = useState(""),
    [password, setPassword] = useState("");
  const [role, setRole] = useState("WORKER");
  function submit(write) {
    if (tab === "users")
      return row
        ? write("/accounts/" + row.id + "/active?active=" + !row.active, {})
        : write("/accounts", { username, name, role, password });
    const path = "/" + tab + (row ? "/" + row.id : "");
    if (tab === "areas") return write(path, { title, active });
    const base = {
      title,
      priceCent: cents(price),
      durationMin,
      active,
      version: row?.version || 0,
    };
    if (tab === "extras") return write(path, { ...base, serviceId, maxQty });
    return write(path, {
      ...base,
      description,
      checklist: checklist
        .split("\n")
        .map((x) => x.trim())
        .filter(Boolean),
    });
  }
  return (
    <Editor
      title={
        tab === "users"
          ? row
            ? row.active
              ? "停用账号"
              : "启用账号"
            : "新建账号"
          : (row ? "编辑" : "新增") + tables[tab].title
      }
      close={close}
      onSuccess={saved}
      submit={submit}
    >
      {tab === "users" ? (
        row ? (
          <p>
            确认{row.active ? "停用" : "启用"}「{row.display_name}
            」？停用会撤销该账号的会话。
          </p>
        ) : (
          <>
            <Field name="登录账号" required>
              <Text
                name="登录账号"
                value={username}
                onChange={setUsername}
                maxLength={40}
              />
            </Field>
            <Field name="姓名" required>
              <Text
                name="姓名"
                value={name}
                onChange={setName}
                maxLength={80}
              />
            </Field>
            <Field name="角色" required>
              <SelectField
                name="角色"
                items={options(roles)}
                value={role}
                onChange={setRole}
              />
            </Field>
            <Field name="初始密码（至少12位）" required>
              <Input.Password
                aria-label="初始密码"
                autoComplete="new-password"
                value={password}
                onChange={setPassword}
              />
            </Field>
          </>
        )
      ) : (
        <>
          <Field name="名称" required>
            <Text
              name="名称"
              value={title}
              onChange={setTitle}
              maxLength={80}
            />
          </Field>
          {tab === "extras" && !row && (
            <Field name="适用服务" required>
              <SelectField
                name="适用服务"
                value={serviceId}
                onChange={setService}
                items={choose(directory.services.filter((x) => x.active))}
              />
            </Field>
          )}
          {tab !== "areas" && (
            <div className="form-columns">
              <Field name="单价（元）" required>
                <Text name="单价" value={price} onChange={setPrice} />
              </Field>
              <Field name="工时（分钟）" required>
                <span hidden id="catalog-duration-label">工时（分钟）</span>
                <NumberPicker
                  aria-labelledby="catalog-duration-label"
                  value={durationMin}
                  min={tab === "services" ? 15 : 0}
                  max={tab === "services" ? 720 : 360}
                  onChange={setDuration}
                />
              </Field>
            </div>
          )}
          {tab === "extras" && (
            <Field name="单次限购" required>
              <span hidden id="catalog-limit-label">单次限购</span>
              <NumberPicker
                aria-labelledby="catalog-limit-label"
                min={1}
                max={20}
                value={maxQty}
                onChange={setMax}
              />
            </Field>
          )}
          {tab === "services" && (
            <>
              <Field name="服务说明">
                <Input.TextArea
                  aria-label="服务说明"
                  value={description}
                  onChange={setDescription}
                  maxLength={500}
                />
              </Field>
              <Field name="验收清单（每行一项）" required>
                <Input.TextArea
                  aria-label="验收清单"
                  value={checklist}
                  onChange={setChecklist}
                  rows={4}
                  maxLength={1000}
                />
              </Field>
            </>
          )}
          <Checkbox checked={active} onChange={setActive}>
            启用
          </Checkbox>
        </>
      )}
    </Editor>
  );
}

export function Addresses({ actor, directory }) {
  const [rev, refresh] = useState(0),
    [editor, edit] = useState(null),
    [toggle, setToggle] = useState(null);
  const result = useQuery(
    "/addresses?" +
      new URLSearchParams({ customerId: actor.id, includeInactive: true }),
    rev,
  );
  return (
    <>
      <Heading title="服务地址">
        <Button type="primary" onClick={() => edit({})}>
          新增地址
        </Button>
      </Heading>
      <Result value={result} retry={() => refresh((x) => x + 1)}>
        {(rows) => (
          <List
            className="service-address-list"
            dataSource={rows}
            emptyContent="暂无地址"
            renderItem={(x) => (
              <List.Item
                key={x.id}
                title={
                  <div className="actions">
                    <strong>
                      {x.contact_name} · {x.phone}
                    </strong>
                    <Status
                      value={
                        !x.active
                          ? "已停用"
                          : !x.area_active
                            ? "区域停用"
                            : "启用"
                      }
                    />
                  </div>
                }
                description={
                  <>
                    <div>
                      {x.area_title} · {x.address_text}
                    </div>
                    {propertyVisit(x) && <div className="subline">上门约定：{propertyVisit(x)}</div>}
                    <div className="actions address-actions">
                      <Button
                        text
                        type="primary"
                        onClick={() => edit({ row: x })}
                      >
                        编辑
                      </Button>
                      <Button
                        text
                        warning={!!x.active}
                        type={x.active ? "normal" : "primary"}
                        onClick={() => setToggle(x)}
                      >
                        {x.active ? "停用" : "恢复使用"}
                      </Button>
                    </div>
                  </>
                }
              />
            )}
          />
        )}
      </Result>
      {editor && (
        <AddressEditor
          customerId={actor.id}
          directory={directory}
          row={editor.row}
          onStale={()=>{edit(null);refresh(n=>n+1);}}
          close={() => edit(null)}
          onSaved={() => refresh((x) => x + 1)}
        />
      )}
      {toggle && (
        <Editor
          title={toggle.active ? "停用地址" : "恢复使用地址"}
          close={() => setToggle(null)}
          onSuccess={() => refresh((x) => x + 1)}
          label={toggle.active ? "确认停用" : "恢复使用"}
          submit={(write) =>
            write(
              "/addresses/" + toggle.id + "/active?active=" + !toggle.active,
              {},
            )
          }
        >
          <p>
            {toggle.area_title} · {toggle.address_text}
          </p>
          {toggle.active && (
            <p>停用后不出现在新预约选项中，已有订单地址不变。</p>
          )}
        </Editor>
      )}
    </>
  );
}

export function Shifts({ actor, directory, initialDay = "", initialArea = "" }) {
  const [view, setView] = useState("week"), [detailId, setDetailId] = useState(null);
  const [copying, setCopying] = useState(false), [orderId, openOrder] = useState("");
  const [blockEdit,setBlockEdit] = useState(null);
  const [cover,setCover] = useState(null),[notice,setNotice] = useState("");
  const [personFilter, filterPerson] = useState(""), [areaFilter, filterArea] = useState(initialArea);
  const [day, setDay] = useState(initialDay || today()),
    [rev, refresh] = useState(0),
    [editor, edit] = useState(null);
  const [workerId, setWorker] = useState(""),
    [areaId, setArea] = useState(""),
    [start, setStart] = useState(""),
    [end, setEnd] = useState(""),
    [reason, setReason] = useState("");
  const days = weekOf(day);
  const result = useQuery(
    "/shifts?" + new URLSearchParams({ day: view === "week" ? days[0] : day, days: view === "week" ? 7 : 1 }),
    rev,
  );
  const worker = actor.role === "WORKER";
  const people = worker ? [{id:actor.id,display_name:actor.name}] : directory.users.filter(u => u.role_code === "WORKER" && u.active);
  const allRows = result.data || [];
  const detail = allRows.find(r => r.id === detailId);
  const free = detail ? gaps(detail.start_at,detail.end_at,[...detail.tasks,...detail.blocks]) : [];
  const inspect = row => setDetailId(row?.id || null);
  const visibleRows = allRows.filter(r => (!personFilter || personFilter === r.worker_id) && (!areaFilter || areaFilter === r.area_id));
  const issue = editor && editor.kind !== "cancel" ? shiftIssue({workerId,areaId,start,end,original:editor.row,rows:allRows}) : "";
  function openShift(row, person = "", date = day, slot) {
    inspect(null);
    setWorker(row?.worker_id || person || personFilter);
    setArea(row?.area_id || (directory.areas.some(a => a.id === areaFilter && a.active) ? areaFilter : ""));
    setStart(row?.start_at || slot?.[0] || date + "T08:00");
    setEnd(row?.end_at || slot?.[1] || date + "T18:00");
    setReason("");
    edit(row ? { kind: "edit", row } : { kind: "new" });
  }
  function reload() {
    refresh((v) => v + 1);
  }
  const staleProps = {
    staleMessage: "班次已变更，请刷新排班",
    staleLabel: "关闭并刷新排班",
    onStale: () => {
      edit(null);
      reload();
    },
  };
  function rowActions(row) {
    return worker ? null : (
      <div className="actions">
        <Button text type="primary" onClick={() => openShift(row)}>
          调整时间
        </Button>
        <Button text warning disabled={row.tasks.length > 0 || row.blocks.length > 0} title="仅无在办订单和停派记录时可取消" onClick={() => { inspect(null); edit({ kind: "cancel", row }); }}>
          取消班次
        </Button>
      </div>
    );
  }
  return (
    <>
      <Heading title={actor.role === "WORKER" ? "我的班次" : "人员排班"}>
        {!worker && view === "week" && <Button disabled={!visibleRows.length} onClick={() => setCopying(true)}>复制到下周</Button>}
        {actor.role !== "WORKER" && (
          <Button type="primary" onClick={() => openShift()}>
            新增班次
          </Button>
        )}
      </Heading>
      {notice && <p role="status" className="hint">{notice}</p>}
      <div className="toolbar">
        <Button.Group>
          <Button type={view === "week" ? "primary" : "normal"} aria-pressed={view === "week"} onClick={() => setView("week")}>周历</Button>
          <Button type={view === "day" ? "primary" : "normal"} aria-pressed={view === "day"} onClick={() => setView("day")}>日列表</Button>
        </Button.Group>
        <Button onClick={() => setDay(addDays(day, view === "week" ? -7 : -1))}>{view === "week" ? "上一周" : "上一天"}</Button>
        <Day
          label="班次日期"
          value={day}
          onChange={(v) => setDay(v || today())}
        />
        <Button onClick={() => setDay(addDays(day, view === "week" ? 7 : 1))}>{view === "week" ? "下一周" : "下一天"}</Button>
        <Button onClick={() => setDay(today())}>今天</Button>
        <Button onClick={() => refresh((x) => x + 1)}>刷新</Button>
      </div>
      <div className="toolbar shift-filters">
        {!worker && <label>保洁员 <SelectField name="筛选保洁员" clear value={personFilter} onChange={filterPerson} items={choose(people,"display_name")} /></label>}
        <label>服务区域 <SelectField name="筛选区域" clear value={areaFilter} onChange={filterArea} items={choose(directory.areas)} /></label>
        {(personFilter || areaFilter) && <Button text type="primary" onClick={() => {filterArea("");filterPerson("");}}>清除筛选</Button>}
      </div>
      <Result value={result} retry={() => refresh((x) => x + 1)}>
        {() => view === "week" ? (
          <>
            <p className="shift-period" aria-live="polite">{days[0]} 至 {days[6]} <span> · {visibleRows.length} 个班次 · {new Set(visibleRows.map(r => r.worker_id)).size} 人已排班</span></p>
            <ShiftWeek day={day} days={days} rows={visibleRows} allRows={allRows}
              people={people.filter(p => (!personFilter || p.id === personFilter) && (!areaFilter || visibleRows.some(r => r.worker_id === p.id)))}
              onDay={d => {setDay(d);setView("day");}} onAdd={worker ? null : (id,d,slot) => openShift(null,id,d,slot)} onInspect={inspect} />
          </>
        ) : (
          <>
            <div className="desktop-only">
              <Grid
                rows={visibleRows}
                columns={[
                  { key: "display_name", title: "保洁员" },
                  { key: "area_title", title: "区域" },
                  { key: "tasks", title: "在办订单", cell: (tasks,i,row) => <Button text type="primary" onClick={() => inspect(row)}>{tasks.length} 单 · 详情</Button> },
                  {
                    key: "start_at",
                    title: "开始（北京时间）",
                    cell: dateTime,
                  },
                  { key: "end_at", title: "结束（北京时间）", cell: dateTime },
                  ...(actor.role === "WORKER"
                    ? []
                    : [
                        {
                          key: "id",
                          title: "操作",
                          width: 168,
                          cell: (_, i, x) => rowActions(x),
                        },
                      ]),
                ]}
              />
            </div>
            <div className="mobile-only">
              <List
                dataSource={visibleRows}
                emptyContent="暂无班次"
                renderItem={(x) => (
                  <List.Item
                    key={x.id}
                    title={x.display_name + " · " + x.area_title}
                    description={
                      <>
                        <div>
                          {dateTime(x.start_at)} 至 {dateTime(x.end_at)}
                        </div>
                        {rowActions(x)}
                        <Button text type="primary" onClick={() => inspect(x)}>查看班次 · {x.tasks.length} 单</Button>
                      </>
                    }
                  />
                )}
              />
            </div>
          </>
        )}
      </Result>
      {copying && <ShiftCopy day={days[0]} workerId={personFilter} areaId={areaFilter} close={() => setCopying(false)}
        onDone={() => {setDay(addDays(day,7));reload();}} />}
      {orderId && <OrderDetail key={orderId} actor={actor} id={orderId} initialTab="overview"
        openRelated={openOrder} changed={reload} close={() => {openOrder("");reload();}} />}
      {blockEdit && <BlockEditor {...blockEdit} close={() => setBlockEdit(null)} saved={reload} stale={()=>{setBlockEdit(null);reload();}}/>}
      {cover && <ShiftCover shift={cover} close={()=>setCover(null)} onDone={r=>{
        setNotice("已交接 "+r.changed+" 张预约，原人员在所选时段已停派。");reload();
      }}/>}
      {detail && !orderId && !blockEdit && !cover && <Dialog visible title="班次详情" onClose={() => inspect(null)} footer={
        <div className="actions dialog-footer">{rowActions(detail)}<Button onClick={() => inspect(null)}>关闭</Button></div>
      }>
        <dl className="details"><dt>保洁员</dt><dd>{detail.display_name}</dd>
          <dt>服务区域</dt><dd>{detail.area_title}</dd><dt>开始时间</dt><dd>{dateTime(detail.start_at)}</dd>
          <dt>结束时间</dt><dd>{dateTime(detail.end_at)}</dd></dl>
        <h4>在办订单（{detail.tasks.length}）</h4>
        {detail.tasks.length ? <ul className="shift-tasks">{detail.tasks.map(t => <li key={t.order_no}>
          <strong>{t.service_title}</strong> · {states[t.state]}<br/><Button text type="primary" onClick={() => openOrder(t.order_id)}>{t.order_no}</Button> · {dateTime(t.start_at)} 至 {dateTime(t.end_at)}
        </li>)}</ul> : <p>暂无在办订单</p>}
        <div className="split"><h4>临时停派</h4>{!worker && Date.parse(detail.end_at+"+08:00")>Date.now() && <div className="actions">
          {!!detail.tasks.length && <Button text type="primary" onClick={()=>{setCover(detail);setNotice("");}}>替班并停派</Button>}
          <Button text type="primary" onClick={()=>setBlockEdit({shift:detail})}>设置停派时段</Button></div>}</div>
        {detail.blocks.length ? <ul className="shift-tasks">{detail.blocks.map(b=><li key={b.id}>{blockLabels[b.kind]} · {dateTime(b.start_at)} 至 {dateTime(b.end_at)}
          {!worker && <Button text onClick={()=>setBlockEdit({shift:detail,block:b})}>解除停派</Button>}</li>)}</ul> : <p>无停派时段</p>}
        <h4>班内空档</h4>
        {free.length ? <ul className="shift-tasks">{free.map(([a,b]) => <li key={a}>{dateTime(a)} 至 {dateTime(b)} · {durationLabel(minutes(a,b))}</li>)}</ul> : <p>本班次无空档</p>}
      </Dialog>}
      {editor &&
        (editor.kind === "cancel" ? (
          <Editor
            title="取消班次"
            label="确认取消"
            close={() => edit(null)}
            onSuccess={() => refresh((x) => x + 1)}
            {...staleProps}
            submit={(write) =>
              write(
                "/shifts/" +
                  editor.row.id +
                  "/cancel?version=" +
                  editor.row.version,
                {},
              )
            }
          >
            <p>
              {editor.row.display_name} · {dateTime(editor.row.start_at)} 至{" "}
              {dateTime(editor.row.end_at)}
            </p>
          </Editor>
        ) : (
          <Editor
            title={editor.kind === "edit" ? "调整班次时间" : "新增班次"}
            close={() => edit(null)}
            onSuccess={() => {
              setDay(start.split("T")[0]);
              reload();
            }}
            {...staleProps}
            submit={(write) => {
              if (issue) throw new Error(issue);
              return editor.kind === "edit"
                ? write("/shifts/" + editor.row.id + "/edit", {
                    version: editor.row.version,
                    start,
                    end,
                    reason,
                  })
                : write("/shifts", { workerId, areaId, start, end });
            }}
          >
            {editor.kind === "edit" ? (
              <p>
                {editor.row.display_name} · {editor.row.area_title}
              </p>
            ) : (
              <>
                <Field name="保洁员" required>
                  <SelectField
                    name="保洁员"
                    value={workerId}
                    onChange={setWorker}
                    items={choose(
                      directory.users.filter(
                        (x) => x.active && x.role_code === "WORKER",
                      ),
                      "display_name",
                    )}
                  />
                </Field>
                <Field name="服务区域" required>
                  <SelectField
                    name="服务区域"
                    value={areaId}
                    onChange={setArea}
                    items={choose(directory.areas.filter((x) => x.active))}
                  />
                </Field>
              </>
            )}
            <Field name="班次开始" required>
              <Slot label="班次开始" value={start} onChange={setStart} />
            </Field>
            <Field name="班次结束" required>
              <Slot label="班次结束" value={end} onChange={setEnd} />
            </Field>
            {start && end && workerId && areaId && <p className={issue ? "shift-warning" : "hint"} role="status">{issue || "班次时长："+durationLabel(minutes(start,end))}</p>}
            {editor.kind === "edit" && (
              <Field name="调整原因" required>
                <Input.TextArea
                  aria-label="调整原因"
                  value={reason}
                  onChange={setReason}
                  maxLength={300}
                />
              </Field>
            )}
          </Editor>
        ))}
    </>
  );
}

export function Audit() {
  const [page, setPage] = useState(1),
    [rev, refresh] = useState(0);
  const result = useQuery("/audit?page=" + page, rev);
  const names = {
    ACCOUNT_CREATE: "新建账号",
    ACCOUNT_ENABLE: "启用账号",
    ACCOUNT_DISABLE: "停用账号",
    AREA_SAVE: "保存区域",
    SERVICE_SAVE: "保存服务",
    EXTRA_SAVE: "保存加购",
    ADDRESS_SAVE: "保存地址",
    ADDRESS_ENABLE: "恢复使用地址",
    ADDRESS_DISABLE: "停用地址",
    SHIFT_CREATE: "新建班次",
    SHIFT_COPY: "复制班次到下周",
    SHIFT_BLOCK: "设置班内停派",
    SHIFT_COVER: "替班并停派",
    SHIFT_UNBLOCK: "解除班内停派",
    SHIFT_CANCEL: "取消班次",
    SHIFT_EDIT: "调整班次时间",
    SERIES_ASSIGN: "安排周期保洁员",
  };
  return (
    <>
      <Heading title="操作审计">
        <Button onClick={() => refresh((x) => x + 1)}>刷新</Button>
      </Heading>
      <Result value={result} retry={() => refresh((x) => x + 1)}>
        {(r) => (
          <>
            <Grid
              rows={r.rows}
              columns={[
                { key: "gmt_create", title: "时间", cell: time },
                { key: "actor_name", title: "经办人" },
                {
                  key: "action_code",
                  title: "操作",
                  cell: (v) => names[v] || v,
                },
                { key: "object_id", title: "对象编号" },
                { key: "detail", title: "变更说明", cell: (v) => v || "—" },
              ]}
            />
            <Pager page={page} total={r.total} onChange={setPage} />
          </>
        )}
      </Result>
    </>
  );
}

export function Profile({ actor, onLogout }) {
  const [editing, setEditing] = useState(false),
    [current, setCurrent] = useState(""),
    [replacement, setReplacement] = useState("");
  return (
    <>
      <Heading title="个人信息">
        <Button
          type="primary"
          onClick={() => {
            setCurrent("");
            setReplacement("");
            setEditing(true);
          }}
        >
          修改密码
        </Button>
      </Heading>
      <dl className="details">
        <dt>姓名</dt>
        <dd>{actor.name}</dd>
        <dt>账号</dt>
        <dd>{actor.username}</dd>
        <dt>角色</dt>
        <dd>{roles[actor.role]}</dd>
      </dl>
      {editing && (
        <Editor
          title="修改密码"
          close={() => setEditing(false)}
          onSuccess={onLogout}
          submit={() => api("/password", { body: { current, replacement } })}
        >
          <Field name="原密码" required>
            <Input.Password
              aria-label="原密码"
              autoComplete="current-password"
              value={current}
              onChange={setCurrent}
            />
          </Field>
          <Field name="新密码（至少12位）" required>
            <Input.Password
              aria-label="新密码"
              autoComplete="new-password"
              value={replacement}
              onChange={setReplacement}
            />
          </Field>
        </Editor>
      )}
    </>
  );
}
