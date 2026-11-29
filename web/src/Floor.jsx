import React, {useEffect, useRef, useState} from 'react';
import {api, send} from './api';

const formatMoney = (amount, currency) => new Intl.NumberFormat(undefined, {style: 'currency', currency}).format(amount / 100);

export default function Floor({restaurant, hidden = false}) {
  const [tables, setTables] = useState([]);
  const [menu, setMenu] = useState([]);
  const [selected, setSelected] = useState(null);
  const [cart, setCart] = useState([]);
  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);
  const submitting = useRef(false);

  async function refresh() {
    try {
      const [nextTables, nextMenu] = await Promise.all([api('/tables'), api('/menu')]);
      setTables(nextTables);
      setMenu(nextMenu);
      setMessage('');
    } catch (error) { setMessage(error.message); }
  }
  useEffect(() => { refresh(); const timer = setInterval(refresh, 15000); return () => clearInterval(timer); }, []);
  const selectedTable = tables.find(table => table.table_number === selected);
  const items = menu.filter(item => item.available);
  const total = cart.reduce((sum, id) => sum + (menu.find(item => item.id === id)?.price || 0), 0);

  async function changeStatus(status) {
    setBusy(true);
    try { await api(`/tables/${selected}`, send('PUT', {status})); await refresh(); }
    catch (error) { setMessage(error.message); }
    finally { setBusy(false); }
  }
  async function placeOrder() {
    if (submitting.current || !cart.length) return;
    submitting.current = true;
    setBusy(true);
    try {
      const result = await api(`/public/${encodeURIComponent(restaurant.slug)}/orders`, send('POST', {table_number:selected, items:cart, fulfillment:'table'}));
      setCart([]);
      await refresh();
      setMessage(`Order #${result.id} sent to the kitchen.`);
    } catch (error) { setMessage(error.message); }
    finally { submitting.current = false; setBusy(false); }
  }
  function openTable(number) { setSelected(number); setCart([]); setMessage(''); }
  return <section id="floor" className="floor" hidden={hidden}>
    <div className="sectionhead"><div><p className="eyebrow">DINING ROOM</p><h2>Tables</h2><p>Select a table to change its status or take an order.</p></div><button className="secondary" onClick={refresh}>Refresh</button></div>
    {message && <p role="status">{message}</p>}
    <div className="floor-grid">{tables.map(table => <button key={table.table_number} className={`floor-table floor-${table.status}`} onClick={() => openTable(table.table_number)} aria-label={`Table ${table.table_number}, ${table.status}, ${table.active_orders} active orders, ${table.open_requests} requests`}>
      <strong>Table {table.table_number}</strong><span>{table.status}</span><small>{table.active_orders} active orders · {table.open_requests} requests</small>
    </button>)}</div>
    {selectedTable && <div className="floor-panel card">
      <div className="sectionhead"><div><p className="eyebrow">SELECTED TABLE</p><h3>Table {selected}</h3><p>Status: {selectedTable.status}</p></div><button className="secondary" onClick={() => {setSelected(null); setCart([]);}}>Close</button></div>
      <div className="floor-statuses" aria-label="Table status">{['available','occupied','reserved','cleaning'].map(status => <button key={status} className={selectedTable.status === status ? '' : 'secondary'} aria-pressed={selectedTable.status === status} disabled={busy} onClick={() => changeStatus(status)}>{status}</button>)}</div>
      <h3>Take an order</h3><p>Select dishes to send them to the kitchen for this table.</p>
      <div className="floor-menu">{items.map(item => <button key={item.id} className="secondary" disabled={busy || cart.length >= 100} onClick={() => setCart([...cart, item.id])}><span>{item.name}</span><strong>{formatMoney(item.price, restaurant.currency)}</strong></button>)}</div>
      {!items.length && <p>No available menu items.</p>}
      {cart.length > 0 && <div className="floor-cart">{[...new Set(cart)].map(id => {const item=menu.find(entry => entry.id === id); return <div key={id}><span>{cart.filter(entry => entry === id).length} × {item?.name || 'Unavailable item'}</span><button className="text" disabled={busy} onClick={() => setCart(previous => {const next=[...previous];next.splice(next.indexOf(id),1);return next;})}>Remove one</button></div>})}<strong>Total {formatMoney(total, restaurant.currency)}</strong></div>}
      <button disabled={busy || !cart.length} onClick={placeOrder}>{busy ? 'Saving…' : 'Send order to kitchen'}</button>
    </div>}
  </section>;
}
