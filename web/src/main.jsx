import React, {useEffect, useRef, useState} from 'react';
import {createRoot} from 'react-dom/client';
import QRCode from 'qrcode';
import {Html5Qrcode} from 'html5-qrcode';
import './style.css';
import MenuEditor from './MenuEditor';
import Floor from './Floor';
import {api, send} from './api';

const currencies=['EUR','USD','GBP','CHF','CNY','CAD','AUD','INR'];
const money=(value,currency)=>new Intl.NumberFormat(undefined,{style:'currency',currency}).format(value/100);
const restaurantUrl=(slug,table)=>`${location.origin}/r/${encodeURIComponent(slug)}${table ? `?table=${table}#guest-menu` : ''}`;
function Header({signedIn, inManagement, onLogout}) {
  return <header>
    <a href="/" className="brand"><span className="brand-mark" aria-hidden="true"><i/><i/><i/></span>TableMan</a>
    <div className="header-actions">
      {signedIn ? <>
        {!inManagement && <a className="header-link" href="/?owner=1">Restaurant dashboard</a>}
        <button type="button" className="header-signout" onClick={onLogout}>Sign out</button>
      </> : <a className="header-link" href="/?owner=1">Restaurant sign in</a>}
    </div>
  </header>;
}
function Layout({children, signedIn, inManagement, onLogout}) {
  return <><Header signedIn={signedIn} inManagement={inManagement} onLogout={onLogout}/><main>{children}</main></>;
}
function Landing({open, signedIn, onLogout}) {return <div className="landing"><div className="landing-copy"><p className="eyebrow">FOR RESTAURANTS</p><h1>Make every table <em>feel welcome.</em></h1><p className="lead">Bring your menu, table orders and reservation requests together in one welcoming place.</p><div className="landing-actions">{signedIn ? <><button onClick={()=>open('dashboard')}>Open dashboard</button><button className="secondary" onClick={onLogout}>Sign out</button></> : <><button onClick={()=>open('register')}>Create your restaurant</button><button className="secondary" onClick={()=>open('login')}>Sign in</button></>}</div><div className="steps"><div><strong>Your menu</strong><small>Share a link with your guests</small></div><div><strong>Table orders</strong><small>Make ordering easy with QR codes</small></div><div><strong>Reservations</strong><small>Manage requests in one place</small></div></div></div><div className="landing-art"><div className="visual-caption">TableMan · FOR GOOD GATHERINGS</div><div className="plate"><div className="plate-inner">A little more<br/><em>together.</em></div></div><div className="visual-footer">Make room for<br/>good moments.</div></div></div>}
function Auth({mode,onLogin,setMode}) {
  const [message,setMessage]=useState('');
  async function submit(e){e.preventDefault();try{const result=await api(mode==='register'?'/register':'/login',send('POST',Object.fromEntries(new FormData(e.currentTarget))));localStorage.setItem('tablelane_token',result.token);onLogin()}catch(err){setMessage(err.message)}}
  return <div className="auth"><div><p className="eyebrow">Welcome to TableMan</p><h1>A better seat at the table.</h1><p className="lead">Manage your restaurant and welcome your guests.</p></div><form className="card" onSubmit={submit}><h2>{mode==='register'?'Create your restaurant':'Welcome back'}</h2>{mode==='register'&&<label>Restaurant name<input name="name" required maxLength="120"/></label>}<label>Email<input name="email" type="email" required/></label><label>Password<input name="password" type="password" minLength="8" maxLength="72" required/></label><p role="alert">{message}</p><button>{mode==='register'?'Create account':'Sign in'}</button><p><button type="button" className="text" onClick={()=>{setMessage('');setMode(mode==='register'?'login':'register')}}>{mode==='register'?'Already have an account? Sign in':'New to TableMan? Create an account'}</button></p></form></div>
}
function QR({slug,table,name}) {
  const canvas=useRef(null);
  useEffect(()=>{QRCode.toCanvas(canvas.current,restaurantUrl(slug,table),{width:180,margin:2})},[slug,table]);
  function print(){const image=canvas.current.toDataURL();const w=window.open('','_blank');if(!w)return;w.document.title=`Table ${table}`;const heading=w.document.createElement('h1');heading.textContent=`${name} · Table ${table}`;const img=w.document.createElement('img');img.src=image;w.document.body.append(heading,img);img.onload=()=>w.print()}
  return <div className="card qr"><strong>Table {table}</strong><canvas ref={canvas}/><button className="secondary" onClick={print}>Print QR</button></div>
}
function Dashboard({logout}) {
  const [data,setData]=useState(null),[message,setMessage]=useState(''),[editingItem,setEditingItem]=useState(null),[countries,setCountries]=useState([]);
  const [settingsCountry, setSettingsCountry] = useState(null);
  const [providerOptions, setProviderOptions] = useState(null);
  const [selectedProviders, setSelectedProviders] = useState([]);
  const [providerError, setProviderError] = useState('');
  useEffect(() => {
    if (data && settingsCountry === null) setSettingsCountry(data.me.country_code || '');
  }, [data, settingsCountry]);
  useEffect(() => {
    if (settingsCountry === null) return;
    let cancelled = false;
    setProviderOptions(null);
    setProviderError('');
    api(`/providers?country=${encodeURIComponent(settingsCountry)}`).then(result => {
      if (!cancelled) { setProviderOptions(result.providers); setSelectedProviders(result.selected); }
    }).catch(error => { if (!cancelled) setProviderError(error.message); });
    return () => { cancelled = true; };
  }, [settingsCountry]);
  function toggleProvider(id) {
    setSelectedProviders(previous => previous.includes(id) ? previous.filter(value => value !== id) : [...previous, id]);
  }
  const tabs = ['floor', 'kitchen', 'service', 'reservations', 'orders', 'menu', 'tables', 'reports', 'settings'];
  const tabFromHash = () => tabs.includes(location.hash.slice(1)) ? location.hash.slice(1) : 'floor';
  const [activeTab, setActiveTab] = useState(tabFromHash);
  useEffect(() => {
    const updateTab = () => setActiveTab(tabFromHash());
    window.addEventListener('hashchange', updateTab);
    return () => window.removeEventListener('hashchange', updateTab);
  }, []);
  async function load(){try{const [me,menu,orders,reservations,requests,reports]=await Promise.all(['/me','/menu','/orders','/reservations','/requests?active=true','/reports'].map(path=>api(path)));setData({me,menu,orders,reservations,requests,reports})}catch(e){setMessage(e.message)}}
  useEffect(()=>{load();const timer=setInterval(load,15000);return ()=>clearInterval(timer)},[]);
  useEffect(()=>{api('/countries').then(setCountries).catch(error=>setMessage(error.message))},[]);
  async function perform(action){try{await action();await load();setMessage('')}catch(e){setMessage(e.message)}}
  if(!data)return <p role="status">{message||'Loading dashboard…'}</p>;
  const {me,menu,orders,reservations,requests,reports}=data;
  return <><div className="top"><div><p className="eyebrow">RESTAURANT DASHBOARD</p><h1>{me.name}</h1><p>Manage your restaurant and keep orders moving.</p></div></div><nav className="dashboard-nav" aria-label="Restaurant management">{[['floor','Tables'],['kitchen','Kitchen'],['service','Service'],['reservations','Reservations'],['orders','Orders'],['menu','Menu'],['tables','Links & QR'],['reports','Reports'],['settings','Settings']].map(([id,label])=><a key={id} href={`#${id}`} aria-current={activeTab===id?'page':undefined}>{label}</a>)}</nav>{message&&<p role="alert">{message}</p>}
  <Floor restaurant={me} hidden={activeTab!=='floor'}/>
  {activeTab==='kitchen'&&<Kitchen/>}
  <section id="service" hidden={activeTab!=='service'}><div className="sectionhead"><div><p className="eyebrow">DINING ROOM</p><h2>Service requests</h2></div><button className="secondary" onClick={load}>Refresh</button></div><div className="card">{requests.filter(r=>r.status==='new').length?requests.filter(r=>r.status==='new').map(r=><div className="order" key={r.id}><div><strong>Table {r.table_number} · {r.request_type==='bill'?'Bill requested':r.request_type==='water'?'Water requested':'Assistance requested'}</strong><p>{new Date(r.created_at).toLocaleString()}</p></div><button className="secondary" onClick={()=>perform(()=>api(`/requests/${r.id}`,send('PUT',{status:'completed'})))}>Mark done</button></div>):<p>No open service requests.</p>}</div></section>
  <section id="reservations" hidden={activeTab!=='reservations'}><p className="eyebrow">GUEST REQUESTS</p><h2>Reservations</h2><div className="card">{reservations.length?reservations.map(r=><div className="order" key={r.id}><div><strong>{r.guest_name} · {r.party_size} guests</strong><p>{new Date(r.starts_at).toLocaleString()} · {r.contact}</p><small>Contact the guest to confirm the outcome.</small></div><select aria-label="Reservation status" value={r.status} onChange={e=>perform(()=>api(`/reservations/${r.id}`,send('PUT',{status:e.target.value})))}>{['pending','confirmed','declined','cancelled'].map(x=><option key={x}>{x}</option>)}</select></div>):<p>Reservation requests will appear here.</p>}</div></section>
  <section id="orders" hidden={activeTab!=='orders'}><div className="sectionhead"><div><p className="eyebrow">SERVICE</p><h2>Orders</h2></div><button className="secondary" onClick={load}>Refresh</button></div><div className="card">{orders.length?orders.map(o=><div className="order" key={o.id}><div><strong>{o.table_number != null ? `Table ${o.table_number}` : o.fulfillment === 'delivery' ? 'Delivery' : 'Takeaway'} · Order #{o.id}</strong><p>{o.items.map(i=>i.name).join(', ')} · {money(o.total,o.currency)}</p>{o.payment_method&&<p>Payment preference: {o.payment_method === 'cash' ? 'Cash' : 'Card in person'}</p>}{o.fulfillment==='delivery'&&<p>{o.delivery_name} · {o.delivery_phone}<br/>{o.delivery_address}</p>}<small>{new Date(o.created_at).toLocaleString()}</small></div><select aria-label="Order status" value={o.status} onChange={e=>perform(()=>api(`/orders/${o.id}`,send('PUT',{status:e.target.value})))}>{['new','accepted','preparing','ready','completed','cancelled'].map(x=><option key={x}>{x}</option>)}</select></div>):<p>Orders will appear here when guests place them.</p>}</div></section>
  <section id="menu" hidden={activeTab!=='menu'}><p className="eyebrow">YOUR OFFERING</p><h2>Menu</h2><div className="grid"><div className="card">{menu.length?menu.map(item=><div className="item" key={item.id}>{item.photo_url&&<img className="owner-menu-photo" src={item.photo_url} alt=""/>}<div><strong>{item.name}</strong><p>{item.category || 'Uncategorized'} · {item.available ? 'Available' : 'Unavailable'}</p><p>{item.description}</p>{item.allergens&&<p>Allergens: {item.allergens}</p>}<label className="photo-replace">{item.photo_url ? 'Change photo' : 'Add photo'}<input type="file" accept="image/jpeg,image/png" onChange={e=>{const file=e.target.files?.[0];if(!file)return;const formData=new FormData();formData.append('photo',file);perform(()=>api(`/menu/${item.id}/photo`,{method:'PUT',body:formData}));e.target.value=''}}/></label></div><span>{money(item.price,me.currency)}</span><button className="text" onClick={()=>setEditingItem(editingItem===item.id?null:item.id)}>Edit</button><button className="text" onClick={()=>{if(confirm('Remove this menu item?'))perform(()=>api(`/menu/${item.id}`,{method:'DELETE'}))}}>Remove</button>{editingItem===item.id&&<MenuEditor item={item} currency={me.currency} onCancel={()=>setEditingItem(null)} onSave={values=>perform(async()=>{await api(`/menu/${item.id}`,send('PUT',values));setEditingItem(null)})}/>}</div>):<p>Add your first menu item.</p>}</div><form className="card" onSubmit={e=>{e.preventDefault();const form=e.currentTarget;const fields=new FormData(form);const photo=fields.get('photo');const item={name:fields.get('name'),description:fields.get('description'),category:fields.get('category'),allergens:fields.get('allergens'),price:Math.round(Number(fields.get('price'))*100)};const body=new FormData();body.append('item',new Blob([JSON.stringify(item)],{type:'application/json'}));if(photo?.size)body.append('photo',photo);perform(async()=>{await api('/menu',{method:'POST',body});form.reset()})}}><h3>Add an item</h3><label>Name<input name="name" required maxLength="120"/></label><label>Category<input name="category" maxLength="100" placeholder="e.g. Main dishes"/></label><label>Description<textarea name="description" rows="5" maxLength="500"/></label><label>Allergens<input name="allergens" maxLength="500" placeholder="e.g. milk, wheat"/></label><label>Photo <span className="optional">(optional, JPEG or PNG, up to 5 MB)</span><input name="photo" type="file" accept="image/jpeg,image/png"/></label><label>Price in {me.currency}<input name="price" type="number" min="0" step="0.01" required/></label><button>Add to menu</button></form></div></section>
  <section id="tables" hidden={activeTab!=='tables'}><p className="eyebrow">GUEST ACCESS</p><h2>Your restaurant link</h2><p>Share your restaurant page so guests can view your menu, request a reservation and order.</p><p>You can add your booking link to your Google Business Profile where supported.</p><div className="card share-link"><input aria-label="Reservation link" readOnly value={`${restaurantUrl(me.slug)}#book`} onFocus={e=>e.target.select()}/><button className="secondary" onClick={()=>navigator.clipboard?.writeText(`${restaurantUrl(me.slug)}#book`).then(()=>setMessage('Booking link copied')).catch(()=>setMessage('Select the link to copy it.'))}>Copy booking link</button><a className="button-link" href={`${restaurantUrl(me.slug)}#book`} target="_blank" rel="noreferrer">View booking page</a></div><div className="card share-link"><input aria-label="Restaurant link" readOnly value={restaurantUrl(me.slug)} onFocus={e=>e.target.select()}/><button className="secondary" onClick={()=>navigator.clipboard?.writeText(restaurantUrl(me.slug)).then(()=>setMessage('Link copied')).catch(()=>setMessage('Select the link to copy it.'))}>Copy link</button><a className="button-link" href={restaurantUrl(me.slug)} target="_blank" rel="noreferrer">View menu</a></div><h2 className="table-heading">Table QR codes</h2><p>Each code opens the menu and assigns orders to its table. Print a code and place it on that table.</p>{['localhost','127.0.0.1','::1','[::1]'].includes(location.hostname)&&<p className="qr-notice" role="status">These codes use {location.host}, which a guest’s phone cannot reach. Open this dashboard using your computer’s network address or your public domain, then print the codes.</p>}<div className="qrgrid">{Array.from({length:me.tables_count},(_,i)=><QR key={i} slug={me.slug} table={i+1} name={me.name}/>)}</div></section>
  <section id="reports" hidden={activeTab!=='reports'}><p className="eyebrow">COMPLETED ORDERS</p><h2>Reports</h2><div className="card">{reports.length?reports.map(r=><div className="order" key={r.currency}><div><strong>{r.currency}</strong><p>{r.order_count} completed orders</p></div><strong>{money(r.total,r.currency)}</strong></div>):<p>Completed order totals will appear here.</p>}<small>Totals reflect completed orders, grouped by currency.</small></div></section>
  <section id="settings" hidden={activeTab!=='settings'}><p className="eyebrow">YOUR RESTAURANT</p><h2>Settings</h2><form className="card settings" key={`${me.name}-${me.tables_count}-${me.currency}`} onSubmit={e=>{e.preventDefault();const d=Object.fromEntries(new FormData(e.currentTarget));d.tables_count=Number(d.tables_count);d.delivery_enabled=d.delivery_enabled==='on';d.accept_cash=d.accept_cash==='on';d.accept_card=d.accept_card==='on';d.selected_providers=selectedProviders;perform(()=>api('/me',send('PUT',d)))}}><label>Restaurant name<input name="name" defaultValue={me.name} required/></label><label>Number of tables<input name="tables_count" type="number" min="1" max="500" defaultValue={me.tables_count} required/></label><label>Country<select name="country_code" value={settingsCountry ?? ''} onChange={event=>{setProviderOptions(null);setSettingsCountry(event.target.value)}}><option value="">Select country</option>{countries.map(country=><option key={country.code} value={country.code}>{country.name}</option>)}</select></label><label>Currency<select name="currency" defaultValue={me.currency}>{currencies.map(c=><option key={c}>{c}</option>)}</select></label><p>Changing currency keeps menu prices as entered. Previous orders retain their original currency.</p><fieldset className="payment-settings"><legend>Payment methods accepted at the restaurant or on delivery</legend><label className="delivery-toggle"><input name="accept_cash" type="checkbox" defaultChecked={me.accept_cash}/> Cash</label><label className="delivery-toggle"><input name="accept_card" type="checkbox" defaultChecked={me.accept_card}/> Card in person</label><p>Guests pay the restaurant directly. Online payment is not connected.</p></fieldset><label className="delivery-toggle"><input name="delivery_enabled" type="checkbox" defaultChecked={me.delivery_enabled}/> Offer restaurant-managed delivery</label><fieldset className="payment-settings provider-settings"><legend>Payment and delivery services</legend><p>Choose providers relevant to your restaurant. Choices are saved as preferences. They are not connected and cannot process payments or send orders yet.</p>{providerError&&<p role="alert">{providerError}</p>}{providerOptions===null&&!providerError&&<p role="status">Loading services…</p>}{providerOptions&&settingsCountry===''&&<p>Select a country to see services.</p>}{providerOptions&&settingsCountry!==''&&providerOptions.length===0&&<p>No providers are listed for this country yet.</p>}{providerOptions&&['payment','delivery'].map(type=>{const group=providerOptions.filter(provider=>provider.type===type);return group.length>0&&<div key={type}><h3>{type==='payment'?'Payment services':'Delivery services'}</h3>{group.map(provider=><div className="provider-option" key={provider.id}><label className="delivery-toggle"><input type="checkbox" checked={selectedProviders.includes(provider.id)} onChange={()=>toggleProvider(provider.id)}/>{provider.name}</label><span>Not connected</span><a href={provider.website} target="_blank" rel="noopener noreferrer">Provider details</a></div>)}</div>})}<small>Provider eligibility and local delivery coverage depend on the provider and your location.</small></fieldset><label>Google review link <span className="optional">(optional)</span><input name="google_review_url" type="url" maxLength="2048" defaultValue={me.google_review_url || ''} placeholder="https://g.page/..."/></label><p>Add your Google review link to show a review button on your guest page.</p><button disabled={providerOptions===null}>Save settings</button></form><div className="card settings account-delete"><h3>Delete account</h3><p>Permanently delete your account, restaurant, menu and orders.</p><form onSubmit={async e=>{e.preventDefault();if(!confirm('Permanently delete your account and all restaurant data?'))return;try{await api('/me',send('DELETE',Object.fromEntries(new FormData(e.currentTarget))));logout()}catch(err){setMessage(err.message)}}}><label>Confirm your password<input name="password" type="password" required autoComplete="current-password"/></label><button className="delete-button">Delete account</button></form></div></section></>
}
function Kitchen() {
  const [orders, setOrders] = useState([]);
  const [message, setMessage] = useState('');
  async function load() {
    try { setOrders(await api('/orders?active=true')); setMessage(''); }
    catch (error) { setMessage(error.message); }
  }
  useEffect(() => { load(); const timer = setInterval(load, 15000); return () => clearInterval(timer); }, []);
  async function advance(id, status) {
    try { await api(`/orders/${id}`, send('PUT', {status})); await load(); }
    catch (error) { setMessage(error.message); }
  }
  const active = orders.filter(order => ['new', 'accepted', 'preparing', 'ready'].includes(order.status));
  return <section className="kitchen"><div className="sectionhead"><div><p className="eyebrow">ORDER QUEUE</p><h1>Kitchen display</h1><p>New and active orders refresh every 15 seconds.</p></div><button className="secondary" onClick={load}>Refresh</button></div>{message&&<p role="alert">{message}</p>}<div className="kitchen-grid">{active.length?active.map(order=><article className="card kitchen-ticket" key={order.id}><div className="sectionhead"><strong>#{order.id} · {order.table_number!=null?`Table ${order.table_number}`:order.fulfillment==='delivery'?'Delivery':'Takeaway'}</strong><span className="table-pill">{order.status}</span></div><p>{new Date(order.created_at).toLocaleString()}</p><ul>{order.items.map((item,index)=><li key={index}>{item.name}</li>)}</ul><div className="guest-actions">{order.status==='new'&&<><button onClick={()=>advance(order.id,'accepted')}>Accept</button><button className="secondary" onClick={()=>advance(order.id,'cancelled')}>Reject</button></>}{order.status==='accepted'&&<button onClick={()=>advance(order.id,'preparing')}>Start preparing</button>}{order.status==='preparing'&&<button onClick={()=>advance(order.id,'ready')}>Mark ready</button>}{order.status==='ready'&&<button onClick={()=>advance(order.id,'completed')}>Mark completed</button>}</div></article>):<div className="card"><p>No active orders.</p></div>}</div></section>;
}
function Scanner({slug,onClose}) {
  const [message,setMessage]=useState('');
  useEffect(()=>{let scanner=new Html5Qrcode('reader'),closed=false,stopping=false;async function stop(){if(scanner.isScanning&&!stopping){stopping=true;await scanner.stop()}}scanner.start({facingMode:'environment'},{fps:10,qrbox:{width:220,height:220}},async value=>{try{const u=new URL(value);const path=u.pathname.match(/^\/r\/([^/]+)\/?$/);const scanned=path?decodeURIComponent(path[1]):u.searchParams.get('restaurant');const table=Number(u.searchParams.get('table'));if(u.origin!==location.origin||scanned!==slug||!Number.isInteger(table)||table<1)throw Error();await stop();location.href=restaurantUrl(slug,table)}catch{setMessage('Please scan a table code for this restaurant.')}},()=>{}).then(()=>{if(closed)stop()}).catch(()=>{if(!closed)setMessage('Camera unavailable. Use your phone camera to scan the table code.')});return()=>{closed=true;stop().catch(()=>{})}},[slug]);
  return <div className="modal-backdrop"><div role="dialog" aria-modal="true" aria-labelledby="scanner-title" className="scanner-panel"><div className="scanner-heading"><h2 id="scanner-title">Scan your QR code</h2><button className="icon-button" onClick={onClose} aria-label="Close scanner">×</button></div><p>Point your camera at your table code.</p><div id="reader"/><p role="status">{message}</p></div></div>
}
function Guest({slug,initialTable}) {
  const [restaurant,setRestaurant]=useState(null),[table]=useState(initialTable),[cart,setCart]=useState([]),[scanner,setScanner]=useState(false),[message,setMessage]=useState(''),[booking,setBooking]=useState(''),[serviceMessage,setServiceMessage]=useState(''),[fulfillment,setFulfillment]=useState('takeaway'),[paymentMethod,setPaymentMethod]=useState(''),[delivery,setDelivery]=useState({name:'',phone:'',address:''});
  const orderPending=useRef(false), bookingPending=useRef(false);
  useEffect(()=>{api('/public/'+encodeURIComponent(slug)).then(r=>{if(initialTable!==null&&(!Number.isInteger(initialTable)||initialTable<1||initialTable>r.tables_count))throw Error('This table is unavailable');setRestaurant(r)}).catch(e=>setMessage(e.message))},[slug,initialTable]);
  useEffect(()=>{document.title=restaurant ? `${restaurant.name} | TableMan` : 'TableMan'; return ()=>{document.title='TableMan'}},[restaurant]);
  useEffect(()=>{if(restaurant && location.hash==='#book') document.getElementById('book')?.scrollIntoView(); else if(restaurant && table!==null && location.hash==='#guest-menu') document.getElementById('guest-menu')?.scrollIntoView();},[restaurant,table]);
  if(!restaurant)return <div className="error-page"><h1>{message?'Unable to open menu':'Loading menu…'}</h1><p>{message}</p></div>;
  const total=cart.reduce((sum,id)=>sum+restaurant.menu.find(i=>i.id===id).price,0);
  const categories=[...new Set(restaurant.menu.map(item=>item.category?.trim() || 'Other'))];
  async function book(e){e.preventDefault();if(bookingPending.current)return;const form=e.currentTarget;const d=Object.fromEntries(new FormData(form));const date=new Date(d.starts_at);if(!Number.isFinite(date.getTime())||date<=new Date()){setBooking('Choose a future date and time.');return}d.starts_at=date.toISOString();d.party_size=Number(d.party_size);bookingPending.current=true;try{await api(`/public/${encodeURIComponent(slug)}/reservations`,send('POST',d));form.reset();setBooking('Request sent. The restaurant will contact you about your booking.')}catch(err){setBooking(err.message)}finally{bookingPending.current=false}}
  async function requestService(type){try{await api(`/public/${encodeURIComponent(slug)}/requests`,send('POST',{table_number:table,request_type:type}));setServiceMessage('Your request was sent to the restaurant.')}catch(e){setServiceMessage(e.message)}}
  async function order(){if(orderPending.current)return;if((restaurant.accept_cash||restaurant.accept_card)&&!paymentMethod){setMessage('Choose a payment method.');return}if(paymentMethod && ((paymentMethod==='cash'&&!restaurant.accept_cash)||(paymentMethod==='card'&&!restaurant.accept_card))){setMessage('This payment method is unavailable. Refresh the page.');return}if(table===null&&fulfillment==='delivery'&&(!delivery.name.trim()||!delivery.phone.trim()||!delivery.address.trim())){setMessage('Enter your name, phone number and delivery address.');return}orderPending.current=true;try{const r=await api(`/public/${encodeURIComponent(slug)}/orders`,send('POST',{table_number:table,items:cart,fulfillment:table!==null?'table':fulfillment,payment_method:paymentMethod||null,delivery_name:delivery.name,delivery_phone:delivery.phone,delivery_address:delivery.address}));setCart([]);setMessage(`Order #${r.id} sent to the restaurant.`)}catch(e){setMessage(e.message)}finally{orderPending.current=false}}
  return <div className="guest"><div className="guest-hero"><div><p className="eyebrow">WELCOME TO</p><h1>{restaurant.name}</h1><p>Make yourself at home. Good food is just a few taps away.</p></div><div className="guest-hero-mark">✳</div></div><div className="guest-actions"><a href="#guest-menu" className="button-link">View menu</a><a href="#book" className="button-link">Request a table</a>{restaurant.google_review_url&&<a className="button-link review-link" href={restaurant.google_review_url} target="_blank" rel="noopener noreferrer">Review us on Google</a>}<button className="secondary" onClick={()=>setScanner(true)}>Scan table QR</button></div><div className="guest-menu-head" id="guest-menu"><div><p className="eyebrow">MADE FOR SHARING</p><h2>Take a look at the menu.</h2></div><span className="table-pill">{table!==null?`Table ${table}`:fulfillment==='delivery'?'Delivery':'Takeaway'}</span></div><div className="menu-categories">{restaurant.menu.length?categories.map(category=><section className="menu-category" key={category}><h3>{category}</h3><div className="menu-list">{restaurant.menu.filter(item=>(item.category?.trim() || 'Other')===category).map(item=><div className="menu-item" key={item.id}>{item.photo_url&&<img className="guest-menu-photo" src={item.photo_url} alt=""/>}<div className="menu-item-copy"><h3>{item.name}</h3><p>{item.description}</p>{item.allergens&&<p>Allergens: {item.allergens}</p>}<strong>{money(item.price,restaurant.currency)}</strong>{!item.available&&<p>Currently unavailable</p>}</div><button className="add-button" disabled={!item.available||cart.length>=100} aria-label={`Add ${item.name}`} onClick={()=>setCart([...cart,item.id])}>+</button></div>)}</div></section>):<div className="card"><p>The menu is being prepared.</p></div>}</div>{table!==null&&<section className="guest-service"><p className="eyebrow">AT YOUR TABLE</p><h2>Need something?</h2><div className="guest-actions"><button className="secondary" onClick={()=>requestService('assistance')}>Request assistance</button><button className="secondary" onClick={()=>requestService('water')}>Request water</button><button className="secondary" onClick={()=>requestService('bill')}>Request the bill</button></div><p role="status">{serviceMessage}</p></section>}{table===null&&restaurant.delivery_enabled&&<section className="fulfillment"><p className="eyebrow">YOUR ORDER</p><h2>How would you like your order?</h2><div className="card fulfillment-options"><label><input type="radio" name="fulfillment" value="takeaway" checked={fulfillment==='takeaway'} onChange={()=>setFulfillment('takeaway')}/> Takeaway</label>{restaurant.delivery_enabled&&<label><input type="radio" name="fulfillment" value="delivery" checked={fulfillment==='delivery'} onChange={()=>setFulfillment('delivery')}/> Restaurant delivery</label>}{fulfillment==='delivery'&&<><p>The restaurant will contact you about delivery.</p><label>Name<input maxLength="120" value={delivery.name} onChange={e=>setDelivery({...delivery,name:e.target.value})}/></label><label>Phone<input type="tel" maxLength="60" value={delivery.phone} onChange={e=>setDelivery({...delivery,phone:e.target.value})}/></label><label>Delivery address<textarea rows="3" maxLength="500" value={delivery.address} onChange={e=>setDelivery({...delivery,address:e.target.value})}/></label></>}</div></section>}{(restaurant.accept_cash||restaurant.accept_card)&&<section className="payment-preference"><p className="eyebrow">PAYMENT</p><h2>How will you pay?</h2><div className="card fulfillment-options">{restaurant.accept_cash&&<label><input type="radio" name="payment_method" value="cash" checked={paymentMethod==='cash'} onChange={()=>setPaymentMethod('cash')}/> Cash in person</label>}{restaurant.accept_card&&<label><input type="radio" name="payment_method" value="card" checked={paymentMethod==='card'} onChange={()=>setPaymentMethod('card')}/> Card in person</label>}<p>Pay the restaurant directly when you receive your order.</p></div></section>}<section id="book"><p className="eyebrow">JOIN US</p><h2>Request a table</h2><p>Send a request to the restaurant. Your booking is confirmed when the restaurant contacts you.</p><form className="card booking-form" onSubmit={book}><label>Your name<input name="guest_name" maxLength="120" required/></label><label>Email or phone<input name="contact" maxLength="200" required/></label><label>Guests<input name="party_size" type="number" min="1" max="50" defaultValue="2" required/></label><label>Date and time<input name="starts_at" type="datetime-local" required/></label><button>Send request</button><p role="status">{booking}</p></form></section>{scanner&&<Scanner slug={slug} onClose={()=>setScanner(false)}/>}<div className="card checkout"><div className="checkout-summary"><strong>Your order</strong><p>{cart.length} items · {money(total,restaurant.currency)}</p><p role="status">{message}</p></div>{cart.length>0&&<div className="cart-items">{[...new Set(cart)].map(id=>{const item=restaurant.menu.find(entry=>entry.id===id);return <div key={id}><span>{cart.filter(entry=>entry===id).length} × {item.name}</span><button type="button" className="text" onClick={()=>setCart(previous=>{const next=[...previous];next.splice(next.indexOf(id),1);return next})} aria-label={`Remove one ${item.name}`}>Remove one</button></div>})}</div>}<span className="table-pill">{table!==null?`Table ${table}`:fulfillment==='delivery'?'Delivery':'Takeaway'}</span><button disabled={!cart.length} onClick={order}>Place order</button><button className="text" disabled={!cart.length} onClick={()=>setCart([])}>Clear</button></div></div>
}
function App() {
  const params = new URLSearchParams(location.search);
  const path = location.pathname.match(/^\/r\/([^/]+)\/?$/);
  const slug = path ? decodeURIComponent(path[1]) : params.get('restaurant');
  const [signedIn, setSignedIn] = useState(() => Boolean(localStorage.getItem('tablelane_token')));
  const [mode, setMode] = useState(() => {
    const hasToken = Boolean(localStorage.getItem('tablelane_token'));
    if (params.has('kitchen') && hasToken) return 'kitchen';
    if (params.has('owner') || params.has('kitchen')) return hasToken ? 'dashboard' : 'login';
    return 'landing';
  });

  function logout() {
    localStorage.removeItem('tablelane_token');
    setSignedIn(false);
    setMode('landing');
  }

  useEffect(() => {
    const token = localStorage.getItem('tablelane_token');
    if (!signedIn || !token) return;
    const controller = new AbortController();
    fetch('/api/me', {headers: {Authorization: `Bearer ${token}`}, signal: controller.signal})
      .then(response => {
        if (response.status === 401 && localStorage.getItem('tablelane_token') === token) logout();
      })
      .catch(() => {});
    return () => controller.abort();
  }, [signedIn]);

  useEffect(() => {
    function syncSession(event) {
      if (event.key !== 'tablelane_token' && event.key !== null) return;
      const hasToken = Boolean(localStorage.getItem('tablelane_token'));
      setSignedIn(hasToken);
      if (!hasToken) setMode('landing');
    }
    window.addEventListener('storage', syncSession);
    return () => window.removeEventListener('storage', syncSession);
  }, []);

  const inManagement = !slug && (mode === 'dashboard' || mode === 'kitchen');
  return <Layout signedIn={signedIn} inManagement={inManagement} onLogout={logout}>
    {slug ? <Guest slug={slug} initialTable={params.has('table') ? Number(params.get('table')) : null}/>
      : mode === 'kitchen' ? <Kitchen/>
      : mode === 'dashboard' ? <Dashboard logout={logout}/>
      : mode === 'landing' ? <Landing open={setMode} signedIn={signedIn} onLogout={logout}/>
      : <Auth mode={mode} setMode={setMode} onLogin={() => {setSignedIn(true); setMode('dashboard');}}/>}
  </Layout>;
}

createRoot(document.getElementById('app')).render(<App/>);
