// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React, { useEffect, useRef, useState } from "react";
import {
  Button,
  DatePicker,
  Dialog,
  Form,
  Input,
  Loading,
  Message,
  Pagination,
  Select,
  Table,
} from "@alifd/next";
import moment from "moment";
import "moment/dist/locale/zh-cn";
import { api } from "./api.js";

moment.locale("zh-cn");

export const states = {
  PENDING: "待派工",
  ASSIGNED: "待接单",
  ACCEPTED: "待上门",
  ARRIVED: "已到场",
  WORKING: "服务中",
  REVIEW: "待验收",
  DONE: "已验收",
  CANCELLED: "已取消",
};
export const roles = {
  ADMIN: "管理员",
  DISPATCH: "调度员",
  WORKER: "保洁员",
  CUSTOMER: "客户",
  FINANCE: "财务",
};
export const channels = {
  CASH: "现金",
  BANK: "银行转账",
  POS: "POS",
  OTHER: "其他",
};
export const actions = {
  REPORT_ACCESS: "报告入户受阻",
  CLEAR_ACCESS: "确认入户条件已恢复",
  ON_MY_WAY: "登记出发",
  REMIND_ACCEPT: "提醒接单",
  REMIND_REVIEW: "提醒客户验收",
  ONSITE_NEW:"申请改约或取消",ONSITE_APPROVE:"同意申请",ONSITE_DECLINE:"不同意申请",ONSITE_WITHDRAW:"撤回申请",ONSITE_REQUEST:"到场变更申请",
  VISIT_BRIEF: "填写上门交底",
  FIELD_UPDATE: "填写现场反馈",
  BOOK: "预约",
  ASSIGN: "派工",
  UNASSIGN: "撤回派工",
  RESCHEDULE: "改约",
  REWORK: "退回返工",
  CANCEL: "取消预约",
  ACCEPT: "接单",
  DECLINE: "退单",
  ARRIVE: "到场",
  START: "开始服务",
  COMPLETE: "提交验收",
  EXTRAS_CHANGE: "调整加购",
  SAVE_CHECKS: "登记清单进度",
  CONFIRM: "确认验收",
  RECEIPT: "登记线下收款",
  VOID_RECEIPT: "作废收款登记",
};
export const options = (dictionary) =>
  Object.entries(dictionary).map(([value, label]) => ({ value, label }));
export const money = (cents) => "¥" + (Number(cents || 0) / 100).toFixed(2);
export const dateTime = (x) => (x ? x.replace("T", " ") : "—");
export const time = (x) =>
  x
    ? new Intl.DateTimeFormat("zh-CN", {
        dateStyle: "short",
        timeStyle: "short",
        timeZone: "Asia/Shanghai",
      }).format(x)
    : "—";
export const today = () =>
  new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" }).format(
    new Date(),
  );
export function Status({ value }) {
  const tone = ["DONE", "启用", "已登记", "已收清"].includes(value)
    ? "green"
    : ["ASSIGNED", "ACCEPTED", "ARRIVED", "WORKING", "部分收款"].includes(value)
      ? "blue"
      : ["PENDING", "REVIEW", "未收款","入户受阻"].includes(value)
        ? "amber"
        : "gray";
  return (
    <span className="status">
      <i aria-hidden className={tone} />
      {states[value] || value}
    </span>
  );
}
export function Heading({ title, children }) {
  return (
    <header className="page-heading">
      <h1>{title}</h1>
      <div className="actions">{children}</div>
    </header>
  );
}
export function Result({ value, retry, children }) {
  if (value.loading)
    return (
      <div className="loading">
        <Loading visible tip="正在读取" />
      </div>
    );
  if (value.error)
    return (
      <Message type="error" title={value.error}>
        {retry && (
          <Button text type="primary" onClick={retry}>
            重试
          </Button>
        )}
      </Message>
    );
  return value.data !== undefined ? children(value.data) : null;
}
export function Grid({ rows, columns, empty = "暂无记录", min = 600 }) {
  return (
    <div className="table-scroll">
      <Table
        dataSource={rows}
        primaryKey="id"
        hasBorder={false}
        emptyContent={empty}
        style={{ minWidth: min }}
      >
        {columns.map(({ key, title, width, cell }) => (
          <Table.Column
            key={key}
            dataIndex={key}
            title={title}
            width={width}
            cell={cell}
          />
        ))}
      </Table>
    </div>
  );
}
export function Pager({ page, total, size = 20, onChange }) {
  if (!total) return null;
  return (
    <div className="pager">
      <span>共 {total} 条</span>
      <Pagination
        current={page}
        total={total}
        pageSize={size}
        onChange={onChange}
        hideOnlyOnePage
        showJump={false}
      />
    </div>
  );
}
export function Field({ name, required, children }) {
  return (
    <Form.Item label={name} required={required}>
      {children}
    </Form.Item>
  );
}
export function Day({ value, onChange, label = "日期" }) {
  return (
    <DatePicker
      value={value ? moment(value, "YYYY-MM-DD", true) : null}
      format="YYYY-MM-DD"
      aria-label={label}
      onChange={(x) => onChange(x ? x.format("YYYY-MM-DD") : "")}
    />
  );
}
export function Slot({ value, onChange, label = "时间" }) {
  const [day = "", clock = ""] = (value || "").split("T");
  return (
    <div className="actions">
      <Day
        value={day}
        label={label + "日期"}
        onChange={(x) => onChange(x + "T" + clock)}
      />
      <Input
        aria-label={label + "时刻"}
        placeholder="HH:mm，如 14:30"
        maxLength={5}
        value={clock}
        state={
          clock.length === 5 && !/^([01][0-9]|2[0-3]):[0-5][0-9]$/.test(clock)
            ? "error"
            : undefined
        }
        onChange={(x) => onChange(day + "T" + x)}
      />
    </div>
  );
}
export function Text({ value, onChange, name, ...rest }) {
  return (
    <Input
      aria-label={name}
      value={value ?? ""}
      onChange={onChange}
      {...rest}
    />
  );
}
export function SelectField({ value, onChange, name, items, clear = false }) {
  return (
    <Select
      aria-label={name}
      placeholder={"选择" + name}
      dataSource={items}
      value={value || undefined}
      onChange={(x) => onChange(x || "")}
      hasClear={clear}
      showSearch
    />
  );
}

/** 弹层内保留未确认请求标识，网络中断后同正文重试不会产生重复订单。 */
export function Editor({
  title,
  close,
  submit,
  onSuccess,
  onStale,
  staleMessage = "订单已更新，请刷新",
  staleLabel = "关闭并刷新订单",
  label = "保存",
  submitDisabled = false,
  errorRevision = 0,
  children,
}) {
  const [busy, setBusy] = useState(false),
    [error, setError] = useState(null);
  const gate = useRef(false),
    previous = useRef(null);
  useEffect(() => setError(null), [errorRevision]);
  async function save() {
    if (gate.current || submitDisabled) return;
    gate.current = true;
    setBusy(true);
    setError(null);
    try {
      const result = await submit((path, body) => {
        const fingerprint = JSON.stringify([path, body]);
        if (previous.current?.fingerprint !== fingerprint)
          previous.current = { fingerprint, key: crypto.randomUUID() };
        return api(path, { body, key: previous.current.key });
      });
      onSuccess?.(result);
      close();
    } catch (e) {
      setError(e);
    } finally {
      gate.current = false;
      setBusy(false);
    }
  }
  return (
    <Dialog
      visible
      title={title}
      className="editing-dialog"
      onClose={busy ? undefined : close}
      closeMode={busy ? [] : ["close", "esc"]}
      shouldUpdatePosition
      autoFocus
      footer={
        <div className="actions dialog-footer">
          <Button disabled={busy} onClick={close}>
            取消
          </Button>
          <Button type="primary" disabled={submitDisabled} loading={busy} onClick={save}>
            {label}
          </Button>
        </div>
      }
    >
      {error && (
        <Message type="error" className="block-message" title={error.message}>
          {onStale &&
            error.status === 409 &&
            error.message === staleMessage && (
              <Button text type="primary" onClick={onStale}>
                {staleLabel}
              </Button>
            )}
        </Message>
      )}
      <Form
        component="div"
        field={false}
        className="business-form"
        labelAlign="top"
      >
        {children}
      </Form>
    </Dialog>
  );
}
export function cents(value) {
  const text = String(value ?? "").trim();
  if (!/^\d{1,8}(\.\d{1,2})?$/.test(text))
    throw new Error("金额请填写数字，最多两位小数");
  const [yuan, fraction = ""] = text.split(".");
  return Number(yuan) * 100 + Number(fraction.padEnd(2, "0"));
}
