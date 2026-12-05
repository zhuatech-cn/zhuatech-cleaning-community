// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React, { useEffect, useRef, useState } from "react";
import {
  Button,
  Checkbox,
  Input,
  List,
  Message,
  NumberPicker,
  Select,
} from "@alifd/next";
import { api, useQuery } from "./api.js";
import { SlotFinder } from "./Availability.jsx";
import { activeFirstOnly, reconcileSelection, reusableAddress } from "./bookingCatalog.js";
import ExtraSelector from "./ExtraSelector.jsx";
import {entryModes,petNotices,visitChoices,propertyVisit} from "./propertyVisit.js";
import {
  Editor,
  Field,
  Result,
  SelectField,
  Slot,
  Text,
  money,
  today,
} from "./common.jsx";

const choices = (rows) => rows.map((x) => ({ value: x.id, label: x.title }));
export function AddressEditor({ customerId, directory, row, close, onSaved,onStale }) {
  const [areaId, setArea] = useState(row?.area_id || ""),
    [name, setName] = useState(row?.contact_name || "");
  const [phone, setPhone] = useState(row?.phone || ""),
    [address, setAddress] = useState(row?.address_text || "");
  const [entryMode,setEntry]=useState(row?.entry_mode || "UNSPECIFIED"),[petNotice,setPet]=useState(row?.pet_notice || "UNSPECIFIED");
  return (
    <Editor
      title={row ? "修改地址" : "新增服务地址"}
      close={close}
      onSuccess={onSaved}
      onStale={onStale}
      staleMessage="地址已更新，请刷新"
      staleLabel="关闭并刷新地址"
      submit={(write) =>
        write("/addresses" + (row ? "/" + row.id : ""), {
          customerId,
          ...(row?{version:row.version}:{}),
          areaId,
          name,
          phone,
          address,
          entryMode,petNotice,
        })
      }
    >
      <Field name="服务区域" required>
        <SelectField
          name="服务区域"
          items={choices(directory.areas.filter((x) => x.active))}
          value={areaId}
          onChange={setArea}
        />
      </Field>
      <Field name="联系人" required>
        <Text name="联系人" value={name} onChange={setName} maxLength={80} />
      </Field>
      <Field name="联系电话" required>
        <Text
          name="联系电话"
          value={phone}
          onChange={setPhone}
          maxLength={32}
        />
      </Field>
      <Field name="详细地址" required>
        <Input.TextArea
          aria-label="详细地址"
          value={address}
          onChange={setAddress}
          maxLength={300}
        />
      </Field>
      <Field name="入户方式"><SelectField name="入户方式" value={entryMode} onChange={setEntry} items={visitChoices(entryModes)}/></Field>
      <Field name="宠物提示"><SelectField name="宠物提示" value={petNotice} onChange={setPet} items={visitChoices(petNotices)}/></Field>
      <p className="hint">用于此后新建的预约；已有预约的上门约定不变。</p>
    </Editor>
  );
}

export function RepeatForm({actor,sourceId,close,onSaved}) {
  const [rev,retry]=useState(0);
  const preset=useQuery("/orders/"+sourceId+"/rebook",rev);
  const directory=useQuery("/directory",rev);
  if(!preset.data || !directory.data) return <section aria-label="准备再次预约">
    <Result value={!preset.data?preset:directory} retry={()=>retry(n=>n+1)}>{()=>null}</Result>
    <Button onClick={close}>返回预约详情</Button></section>;
  return <Booking actor={actor} directory={directory.data} preset={preset.data} close={close} onSaved={onSaved}/>;
}

export default function Booking({ actor, directory, close, onSaved, preset }) {
  const client = actor.role === "CUSTOMER";
  const [customer, setCustomer] = useState(client ? actor.id : preset?.customerId || "");
  return (
    <BookingForm
      key={customer}
      customer={customer}
      setCustomer={setCustomer}
      client={client}
      directory={directory}
      preset={preset}
      close={close}
      onSaved={onSaved}
    />
  );
}

function BookingForm({
  customer,
  setCustomer,
  client,
  directory: initialDirectory,
  preset,
  close,
  onSaved,
}) {
  const [directory, setDirectory] = useState(initialDirectory);
  const [serviceId, setService] = useState(preset?.serviceId || ""),
    [addressId, setAddress] = useState(preset?.addressId || "");
  const [quantities, setQuantities] = useState(preset?.quantities || {}),
    [start, setStart] = useState(today() + "T");
  const [preferPrevious,setPreferPrevious]=useState(false);
  const [firstOnly,setFirstOnly]=useState([]);
  const [visits, setVisits] = useState(1),
    [intervalDays, setInterval] = useState(7),
    [note, setNote] = useState("");
  const [editingAddress, setEditingAddress] = useState(false),
    [revision, refresh] = useState(0);
  const [quote, setQuote] = useState(null),
    [quoting, setQuoting] = useState(false),
    [quoteError, setQuoteError] = useState("");
  const quoteKey = useRef(0);
  const [confirmedQuoteRevision, bumpQuoteRevision] = useState(0);
  useEffect(
    () => () => {
      quoteKey.current++;
    },
    [],
  );
  const addresses = useQuery(
    customer
      ? "/addresses?" + new URLSearchParams({ customerId: customer })
      : null,
    revision,
  );
  const initialAddressChecked=useRef(false);
  const [addressNotice,setAddressNotice]=useState("");
  useEffect(()=>{
    if(!addresses.data || initialAddressChecked.current) return;
    initialAddressChecked.current=true;
    if(!reusableAddress(addresses.data,preset)) {
      setAddress("");
      setAddressNotice("准备表单期间地址簿已变化，请重新选择上门地址。");
    }
  },[addresses.data,preset]);
  const extras = directory.extras.filter(
    (x) => x.active && x.service_id === serviceId,
  );
  const selections = extras
    .map((x) => ({ extraId: x.id, quantity: quantities[x.id] || 0 }))
    .filter((x) => x.quantity > 0);
  const selectedService = directory.services.find((x) => x.id === serviceId);
  const firstOnlyIds=activeFirstOnly(visits,selections,firstOnly);
  const selectedAddress=addresses.data?.find(x=>x.id===addressId && x.active && x.area_active);
  function invalidate() {
    quoteKey.current++;
    setQuote(null);
    setQuoteError("");
    setQuoting(false);
  }
  async function calculate() {
    const key = ++quoteKey.current;
    setQuoting(true);
    setQuote(null);
    setQuoteError("");
    try {
      // 在同一弹窗重新核价，避免使用打开页面时缓存的价格或限购数。
      const latest = await api("/directory");
      if (key !== quoteKey.current) return;
      const next = reconcileSelection(latest, serviceId, quantities, directory);
      setDirectory(latest);
      setService(next.serviceId);
      setQuantities(next.quantities);
      setFirstOnly(old=>old.filter(id=>next.quantities[id]>0));
      if (next.issues.length) {
        setQuoteError(next.issues.join(" ") + " 核对后请重新试算。");
        return;
      }
      const series=visits>1?await api("/quote/series",{body:{serviceId,extras:selections,visits,firstOnlyExtraIds:firstOnlyIds}}):null;
      const result = series?{...series.first,series}:await api("/quote",{body:{serviceId,extras:selections}});
      if (key === quoteKey.current) {
        setQuote(result);
        bumpQuoteRevision((n) => n + 1);
      }
    } catch (e) {
      if (key === quoteKey.current) setQuoteError(e.message);
    } finally {
      if (key === quoteKey.current) setQuoting(false);
    }
  }
  return (
    <>
      {!editingAddress && (
        <Editor
          title={preset?"再约一次":"新建预约"}
          label="提交预约"
          submitDisabled={!quote || !selectedAddress || !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(start)}
          errorRevision={confirmedQuoteRevision}
          close={close}
          onSuccess={onSaved}
          submit={async (write) => {
            if (!quote) throw new Error("请先试算并核对报价");
            try {
              return await write("/orders", {
                ...(preset?{repeatSourceId:preset.sourceId}:{}),
                ...(preset && preferPrevious?{preferPreviousWorker:true}:{}),
                customerId: customer,
                addressId,
                addressVersion:selectedAddress.version,
                serviceId,
                extras: selections,
                quoteFingerprint: quote.fingerprint,
                ...(quote.series?{seriesFingerprint:quote.series.fingerprint,firstOnlyExtraIds:firstOnlyIds}:{}),
                start,
                visits,
                intervalDays,
                note,
              });
            } catch (err) {
              if (err.message === "服务地址已变化，请重新选择") {
                setAddress("");
                refresh(n=>n+1);
                throw err;
              }
              if (err.message === "服务或加购已变更，请重新试算" || err.message === "周期次数或加购适用范围已变化，请重新试算" ||
                  err.message.startsWith("加购数量超过限购范围") || err.status === 404) {
                if(err.status===404) setAddress("");
                invalidate();
                refresh((n) => n + 1);
                throw new Error("预约资料已变化，请核对地址并重新试算报价。");
              }
              throw err;
            }
          }}
        >
          {preset && <>
            <p className="hint">来源预约：{preset.orderNo}。请选择新的上门时间并重新试算；不会沿用原派工和收款。</p>
            {preset.previousWorkerName && <Field name="人员偏好">
              <Checkbox checked={preferPrevious} onChange={setPreferPrevious}>优先安排上次保洁员：{preset.previousWorkerName}</Checkbox>
              <p className="hint">不锁定人员；如原人员不可派，由调度安排其他合适人员。</p>
            </Field>}
            {preset.notes.length>0 && <Message type="warning" title="请核对变更"><ul>{preset.notes.map(n=><li key={n}>{n}</li>)}</ul></Message>}
            {!client && <Field name="原预约客户">{directory.users.find(u=>u.id===customer)?.display_name}</Field>}
          </>}
          {!client && !preset && (
            <Field name="客户" required>
              <SelectField
                name="客户"
                items={directory.users
                  .filter((x) => x.role_code === "CUSTOMER" && x.active)
                  .map((x) => ({
                    value: x.id,
                    label: x.display_name + " · " + x.username,
                  }))}
                value={customer}
                onChange={setCustomer}
              />
            </Field>
          )}
          {customer && (
            <Field name="服务地址" required>
              {addressNotice && <Message type="warning" shape="inline" title={addressNotice}/>}
              <div className="actions">
                <Result value={addresses} retry={() => refresh((x) => x + 1)}>
                  {(rows) => {
                    const items = rows
                      .filter((x) => x.area_active)
                      .map((x) => ({
                        value: x.id,
                        label: x.area_title + " · " + x.address_text,
                      }));
                    return items.length ? (
                      <SelectField
                        name="服务地址"
                        items={items}
                        value={addressId}
                        onChange={value=>{setAddress(value);setAddressNotice("");bumpQuoteRevision(n=>n+1);}}
                      />
                    ) : (
                      <Message
                        type="notice"
                        shape="inline"
                        title="没有可预约的地址，请新增或恢复使用。"
                      />
                    );
                  }}
                </Result>
                <Button
                  text
                  type="primary"
                  onClick={() => setEditingAddress(true)}
                >
                  新增地址
                </Button>
              </div>
              {selectedAddress && <p className="hint">上门联系人：{selectedAddress.contact_name} · {selectedAddress.phone}</p>}
              {propertyVisit(selectedAddress) && <p className="hint">上门约定：{propertyVisit(selectedAddress)}</p>}
            </Field>
          )}
          <Field name="保洁服务" required>
            <SelectField
              name="保洁服务"
              items={choices(directory.services.filter((x) => x.active))}
              value={serviceId}
              onChange={(x) => {
                invalidate();
                setService(x);
                setQuantities({});
                setFirstOnly([]);
              }}
            />
          </Field>
          {selectedService && (
            <p className="muted">
              {selectedService.description} {money(selectedService.price_cent)}{" "}
              / {selectedService.duration_min} 分钟
            </p>
          )}
          {extras.length > 0 && (
            <Field name="加购项目">
              <ExtraSelector extras={extras} quantities={quantities} estimateLabel={visits>1?"首次加购预估":"单次预估"} onChange={(id,qty)=>{
                invalidate();
                setQuantities(old=>({...old,[id]:qty}));
                if(!qty) setFirstOnly(old=>old.filter(v=>v!==id));
              }}/>
            </Field>
          )}
          <Field name="预约开始（北京时间）" required>
            <Slot label="预约" value={start} onChange={setStart} />
            {addressId && serviceId && start.split("T")[0] && <SlotFinder
              key={JSON.stringify([customer,addressId,serviceId,selections,start.split("T")[0],confirmedQuoteRevision])}
              input={{customerId:customer,addressId,serviceId,extras:selections,day:start.split("T")[0]}}
              start={start} onPick={setStart}/>}
          </Field>
          <Field name="服务频次">
            <div className="actions">
              <span hidden id="booking-visits-name">预约次数</span>
              <NumberPicker
                aria-labelledby="booking-visits-name"
                min={1}
                max={12}
                value={visits}
                onChange={n=>{invalidate();setVisits(n);if(!(n>1))setFirstOnly([]);}}
              />{" "}
              次
              {visits > 1 && (
                <Select
                  aria-label="周期"
                  value={intervalDays}
                  onChange={setInterval}
                  dataSource={[
                    { value: 7, label: "每周" },
                    { value: 14, label: "每两周" },
                    { value: 28, label: "每四周" },
                  ]}
                />
              )}
            </div>
          </Field>
          {visits>1 && selections.length>0 && <Field name="加购频次">
            <div className="actions">{selections.map(({extraId})=><Checkbox checked={firstOnlyIds.includes(extraId)} key={extraId}
              onChange={checked=>{invalidate();setFirstOnly(old=>checked?[...old,extraId]:old.filter(x=>x!==extraId));}}>
              仅首次：{extras.find(x=>x.id===extraId)?.title}</Checkbox>)}</div>
            <p className="hint">未勾选的加购随每次预约办理。</p>
          </Field>}
          <Field name="预约备注">
            <Input.TextArea
              aria-label="预约备注"
              value={note}
              onChange={setNote}
              maxLength={500}
            />
          </Field>
          {visits>1 && addressId && serviceId && /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(start) &&
            <SlotFinder series key={JSON.stringify([start,visits,intervalDays,addressId,serviceId,selections,firstOnlyIds,confirmedQuoteRevision])}
              input={{customerId:customer,addressId,serviceId,extras:selections,firstOnlyExtraIds:firstOnlyIds,start,visits,intervalDays}}/>}
          <div className="actions">
            <Button disabled={!serviceId} loading={quoting} onClick={calculate}>
              试算报价
            </Button>
            {quote && (
              <span className="quote-result">
                {quote.series?"首次":"单次"} {money(quote.amountCent)} · {quote.durationMin} 分钟
                {quote.series && <>；后续每次 {money(quote.series.following.amountCent)} · {quote.series.following.durationMin} 分钟；
                  共 {quote.series.visits} 次，合计 {money(quote.series.totalCent)}</>}
              </span>
            )}
          </div>
          {quoteError && <Message type="error" title={quoteError} />}
          {quote && (
            <List size="small" header={quote.series?"周期报价明细":"单次报价明细"}>
              {quote.lines.map((line) => (
                <List.Item key={line.id} title={line.title}>
                  {money(line.unitCent)} × {line.quantity} · 小计 {money(line.unitCent * line.quantity)}
                  {" · "}{line.unitMin * line.quantity} 分钟
                  {quote.series && (firstOnlyIds.includes(line.id)?" · 仅首次":" · 每次")}
                </List.Item>
              ))}
            </List>
          )}
          <p className="hint">提交后由调度确认人员；待派工不代表已锁定班次。</p>
        </Editor>
      )}
      {editingAddress && (
        <AddressEditor
          directory={directory}
          customerId={customer}
          close={() => setEditingAddress(false)}
          onSaved={(r) => {
            refresh((x) => x + 1);
            setAddress(r.id);
          }}
        />
      )}
    </>
  );
}
