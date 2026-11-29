import os
import secrets
from datetime import datetime, timedelta, timezone

import bcrypt
import jwt
import psycopg
from fastapi import FastAPI, HTTPException, Header
from pydantic import BaseModel, Field
from psycopg.rows import dict_row

app = FastAPI()
SECRET = os.environ['JWT_SECRET']
CURRENCIES = {'EUR', 'USD', 'GBP', 'CHF', 'CNY', 'CAD', 'AUD', 'INR'}

def db():
    return psycopg.connect(os.environ['DATABASE_URL'], row_factory=dict_row)

@app.on_event('startup')
def setup():
    with db() as c:
        c.execute('''CREATE TABLE IF NOT EXISTS owners (id SERIAL PRIMARY KEY, email TEXT UNIQUE NOT NULL, password TEXT NOT NULL, name TEXT NOT NULL, tables_count INTEGER NOT NULL DEFAULT 1, slug TEXT UNIQUE NOT NULL)''')
        c.execute("ALTER TABLE owners ADD COLUMN IF NOT EXISTS currency TEXT NOT NULL DEFAULT 'EUR'")
        c.execute('''CREATE TABLE IF NOT EXISTS menu (id SERIAL PRIMARY KEY, owner_id INTEGER NOT NULL REFERENCES owners(id) ON DELETE CASCADE, name TEXT NOT NULL, description TEXT NOT NULL DEFAULT '', price INTEGER NOT NULL CHECK(price >= 0))''')
        c.execute('''CREATE TABLE IF NOT EXISTS orders (id SERIAL PRIMARY KEY, owner_id INTEGER NOT NULL REFERENCES owners(id), table_number INTEGER NOT NULL, items JSONB NOT NULL, total INTEGER NOT NULL, status TEXT NOT NULL DEFAULT 'new', created_at TIMESTAMPTZ NOT NULL DEFAULT now())''')

        c.execute("ALTER TABLE orders ADD COLUMN IF NOT EXISTS currency TEXT NOT NULL DEFAULT 'EUR'")

class Account(BaseModel):
    email: str = Field(min_length=3, max_length=200)
    password: str = Field(min_length=8, max_length=72)
    name: str = Field(default='', max_length=120)
class Settings(BaseModel):
    name: str = Field(min_length=1, max_length=120)
    tables_count: int = Field(ge=1, le=500)
    currency: str | None = None
class DeleteAccount(BaseModel):
    password: str = Field(min_length=1, max_length=72)
class MenuItem(BaseModel):
    name: str = Field(min_length=1, max_length=120)
    description: str = Field(default='', max_length=500)
    price: int = Field(ge=0, le=10000000)
class Order(BaseModel):
    table_number: int = Field(ge=1)
    items: list[int] = Field(min_length=1, max_length=100)
class Status(BaseModel):
    status: str

def owner(authorization: str = Header(default='')):
    try:
        token = authorization.removeprefix('Bearer ')
        owner_id = int(jwt.decode(token, SECRET, algorithms=['HS256'])['sub'])
        with db() as c:
            if not c.execute('SELECT id FROM owners WHERE id=%s', (owner_id,)).fetchone():
                raise ValueError('Account no longer exists')
        return owner_id
    except Exception:
        raise HTTPException(401, 'Please sign in')

def token(id):
    return jwt.encode({'sub': str(id), 'exp': datetime.now(timezone.utc) + timedelta(days=7)}, SECRET, algorithm='HS256')

@app.post('/api/register')
def register(a: Account):
    if not a.name.strip() or '@' not in a.email:
        raise HTTPException(400, 'Enter a restaurant name and valid email')
    try:
        with db() as c:
            row = c.execute('INSERT INTO owners (email,password,name,slug) VALUES (%s,%s,%s,%s) RETURNING id', (a.email.strip().lower(), bcrypt.hashpw(a.password.encode(), bcrypt.gensalt()).decode(), a.name.strip(), secrets.token_urlsafe(12))).fetchone()
            return {'token': token(row['id'])}
    except psycopg.errors.UniqueViolation:
        raise HTTPException(409, 'Email already registered')

@app.post('/api/login')
def login(a: Account):
    with db() as c:
        row = c.execute('SELECT * FROM owners WHERE email=%s', (a.email.strip().lower(),)).fetchone()
        if not row or not bcrypt.checkpw(a.password.encode(), row['password'].encode()):
            raise HTTPException(401, 'Incorrect email or password')
        return {'token': token(row['id'])}

from fastapi import Depends
@app.get('/api/me')
def me(id: int = Depends(owner)):
    with db() as c:
        return c.execute('SELECT id,email,name,tables_count,slug,currency FROM owners WHERE id=%s', (id,)).fetchone()
@app.put('/api/me')
def settings(s: Settings, id: int = Depends(owner)):
    if s.currency is not None and s.currency not in CURRENCIES:
        raise HTTPException(400, 'Unsupported currency')
    with db() as c:
        c.execute('UPDATE owners SET name=%s,tables_count=%s,currency=COALESCE(%s,currency) WHERE id=%s', (s.name, s.tables_count, s.currency, id))
    return {'ok': True}

@app.delete('/api/me')
def delete_account(account: DeleteAccount, id: int = Depends(owner)):
    with db() as c:
        row = c.execute('SELECT password FROM owners WHERE id=%s FOR UPDATE', (id,)).fetchone()
        if not row or not bcrypt.checkpw(account.password.encode(), row['password'].encode()):
            raise HTTPException(401, 'Incorrect password')
        c.execute('DELETE FROM orders WHERE owner_id=%s', (id,))
        c.execute('DELETE FROM owners WHERE id=%s', (id,))
    return {'ok': True}
@app.get('/api/menu')
def menu(id: int = Depends(owner)):
    with db() as c:
        return c.execute('SELECT id,name,description,price FROM menu WHERE owner_id=%s ORDER BY id', (id,)).fetchall()
@app.post('/api/menu')
def add_item(m: MenuItem, id: int = Depends(owner)):
    with db() as c:
        return c.execute('INSERT INTO menu (owner_id,name,description,price) VALUES (%s,%s,%s,%s) RETURNING id', (id,m.name,m.description,m.price)).fetchone()
@app.delete('/api/menu/{item_id}')
def delete_item(item_id: int, id: int = Depends(owner)):
    with db() as c:
        c.execute('DELETE FROM menu WHERE id=%s AND owner_id=%s', (item_id,id))
    return {'ok': True}
@app.get('/api/public/{slug}')
def public_menu(slug: str):
    with db() as c:
        restaurant = c.execute('SELECT id,name,tables_count,currency FROM owners WHERE slug=%s', (slug,)).fetchone()
        if not restaurant: raise HTTPException(404, 'Restaurant not found')
        items = c.execute('SELECT id,name,description,price FROM menu WHERE owner_id=%s ORDER BY id', (restaurant['id'],)).fetchall()
        return {'name': restaurant['name'], 'tables_count': restaurant['tables_count'], 'currency': restaurant['currency'], 'menu': items}
@app.post('/api/public/{slug}/orders')
def place_order(slug: str, order: Order):
    from psycopg.types.json import Jsonb
    with db() as c:
        restaurant = c.execute('SELECT id,tables_count,currency FROM owners WHERE slug=%s FOR UPDATE', (slug,)).fetchone()
        if not restaurant or order.table_number > restaurant['tables_count']: raise HTTPException(404, 'Table not found')
        rows = c.execute('SELECT id,name,price FROM menu WHERE owner_id=%s AND id=ANY(%s)', (restaurant['id'], order.items)).fetchall()
        by_id = {r['id']: r for r in rows}
        if any(i not in by_id for i in order.items): raise HTTPException(400, 'Menu has changed, please refresh')
        items = [by_id[i] for i in order.items]
        result = c.execute('INSERT INTO orders (owner_id,table_number,items,total,currency) VALUES (%s,%s,%s,%s,%s) RETURNING id', (restaurant['id'],order.table_number,Jsonb(items),sum(i['price'] for i in items),restaurant['currency'])).fetchone()
        return result
@app.get('/api/orders')
def orders(id: int = Depends(owner)):
    with db() as c:
        return c.execute('SELECT * FROM orders WHERE owner_id=%s ORDER BY id DESC LIMIT 200', (id,)).fetchall()
@app.put('/api/orders/{order_id}')
def update_order(order_id: int, s: Status, id: int = Depends(owner)):
    if s.status not in ('new','preparing','completed','cancelled'): raise HTTPException(400, 'Invalid status')
    with db() as c:
        c.execute('UPDATE orders SET status=%s WHERE id=%s AND owner_id=%s', (s.status,order_id,id))
    return {'ok': True}
