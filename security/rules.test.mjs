import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { readFile } from 'node:fs/promises'
import { assertFails, assertSucceeds, initializeTestEnvironment } from '@firebase/rules-unit-testing'
import {
  collection, deleteDoc, doc, getDocFromServer, getDocsFromServer, query,
  serverTimestamp, setDoc, where, writeBatch
} from 'firebase/firestore'

// Never let the SDK fall back to a production host. Run with firebase emulators:exec.
const host = process.env.FIRESTORE_EMULATOR_HOST ?? ''
if (!/^(127\.0\.0\.1|localhost):[0-9]+$/.test(host)) throw Error('Start the local Firestore emulator first')
const projectId = 'demo-keelcent'
const marker = 'instance/administrator'
const adminSubject = '100000000000001'
const owner = 'owner'
const actor = randomUUID()
const audit = { createdAt: 1, createdBy: actor, updatedAt: 2, updatedBy: actor, revision: 1, deletedAt: null }
const usd = { currency: 'USD', scale: 2 }

let env, admin, guest, anonymous
function user(uid, sub, provider = 'google.com', verified = true) {
  return env.authenticatedContext(uid, {
    email: uid + '@example.invalid', email_verified: verified,
    firebase: { sign_in_provider: provider, identities: { 'google.com': [sub] } }
  }).firestore()
}

before(async () => {
  env = await initializeTestEnvironment({
    projectId,
    firestore: { host: host.split(':')[0], port: Number(host.split(':')[1]),
      rules: await readFile(new URL('../firestore.rules', import.meta.url), 'utf8') }
  })
  await env.clearFirestore()
  await env.withSecurityRulesDisabled(async ctx => {
    await setDoc(doc(ctx.firestore(), marker), { googleSubject: adminSubject })
  })
  admin = user(owner, adminSubject)
  guest = user('guest', '100000000000002')
  anonymous = env.unauthenticatedContext().firestore()
})

after(async () => { await env?.cleanup() })

function upload(db, {
  uid = owner, pid = randomUUID(), generation = 1, operation = randomUUID(), head = {},
  profile = {}, writeHead = true, writeProfile = true, rows = []
} = {}) {
  const path = 'users/' + uid + '/ledgers/' + pid
  const ledger = doc(db, path)
  const batch = writeBatch(db)
  if (writeHead) batch.set(ledger, {
    ownerId: uid, generation, operation, updatedAt: serverTimestamp(),
    format: 1, count: rows.length + 1, ...head
  })
  if (writeProfile) batch.set(doc(db, path + '/rows/profiles_' + pid), {
    generation, operation, kind: 'profiles', rowId: pid, removed: false,
    data: { ...audit, id: pid, ownerId: actor, name: 'Local household', ...usd, ...profile }
  })
  for (const { kind, id = randomUUID(), fields, overrides, key } of rows) {
    batch.set(doc(db, path + '/rows/' + (key ?? kind + '_' + id)), {
      kind, rowId: id, generation, operation, removed: false,
      data: { ...audit, id, profileId: pid, ...fields }, ...overrides
    })
  }
  return batch.commit()
}

const wallet = { name: 'Cash', ...usd, opening: -125, archivedAt: null }
const expense = {
  kind: 'EXPENSE', amount: 1050, ...usd, categoryId: randomUUID(), accountId: randomUUID(),
  toAccountId: null, payerId: randomUUID(), localDay: 20000, nanoOfDay: 0, zone: 'UTC',
  note: 'Tea', quotes: 'EUR:2:990:;JPY:0:1575:150'
}

test('only the pre-provisioned verified Google subject can read the administrator marker', async () => {
  await assertSucceeds(getDocFromServer(doc(admin, marker)))
  for (const db of [anonymous, guest, user('other', adminSubject, 'password'),
    user('unverified', adminSubject, 'google.com', false)]) {
    await assertFails(getDocFromServer(doc(db, marker)))
  }
  for (const db of [anonymous, guest, admin]) {
    await assertFails(getDocsFromServer(collection(db, 'instance')))
    await assertFails(setDoc(doc(db, marker), { googleSubject: 'impostor' }))
    await assertFails(deleteDoc(doc(db, marker)))
    await assertFails(setDoc(doc(db, 'users/guest'), { admin: true }))
  }
})

test('authentication grants no new profile creation rights', async () => {
  await assertFails(upload(anonymous))
  await assertFails(upload(guest, { uid: 'guest' }))
  await assertFails(upload(user(owner, adminSubject, 'password')))
  await assertFails(upload(user(owner, adminSubject, 'google.com', false)))
  await assertFails(upload(admin, { uid: 'guest' }))
  await assertFails(upload(admin, { head: { ownerId: 'guest' } }))
  await assertFails(upload(admin, { profile: { administrator: true } }))
  await assertFails(upload(admin, { writeProfile: false }))
})

test('all financial shapes in a single atomic initial upload and incremental query', async () => {
  const pid = randomUUID()
  const categories = Array.from({ length: 10 }, (_, i) => ({
    kind: 'categories', id: i === 0 ? expense.categoryId : randomUUID(),
    fields: { name: 'Food ' + i, nameRu: 'Еда ' + i, kind: 'EXPENSE', parentId: null,
      icon: 'GROCERIES', tint: 'DINING', archivedAt: null }
  }))
  const favorites = categories.slice(0, 7).map(({ id }, position) => ({
    kind: 'favorites', fields: { categoryId: id, position }
  }))
  const entryId = randomUUID()
  const bankId = randomUUID()
  const rows = [
    { kind: 'members', id: expense.payerId, fields: { name: 'Me', nameRu: 'Я', identityId: actor, archivedAt: null } },
    { kind: 'accounts', id: expense.accountId, fields: wallet },
    { kind: 'accounts', id: bankId, fields: { ...wallet, currency: 'JPY', scale: 0, name: 'Bank' } },
    ...categories, ...favorites,
    { kind: 'budgets', fields: { categoryId: expense.categoryId, amount: 5000, ...usd } },
    { kind: 'entries', id: entryId, fields: expense },
    { kind: 'entries', fields: { ...expense, kind: 'TRANSFER', categoryId: null, toAccountId: bankId } }
  ]
  await assertSucceeds(upload(admin, { pid, rows }))
  const path = 'users/owner/ledgers/' + pid
  const all = collection(admin, path + '/rows')
  assert.equal((await getDocsFromServer(all)).size, rows.length + 1)
  await assertSucceeds(upload(admin, { pid, generation: 2, head: { count: rows.length + 1 }, rows: [
    { kind: 'entries', id: entryId, fields: { ...expense, revision: 2, deletedAt: 42 } }
  ] }))
  const changed = await assertSucceeds(getDocsFromServer(query(all, where('generation', '>', 1))))
  assert.equal(changed.size, 2)
  assert.equal((await getDocFromServer(doc(all, 'entries_' + entryId))).data().data.deletedAt, 42)
  await assertSucceeds(upload(admin, { pid, generation: 3, head: { count: rows.length }, rows: [
    { kind: 'entries', id: entryId, overrides: { removed: true, data: {} } }
  ] }))
})

test('deny other users, anonymous access, provider changes and client hard deletes', async () => {
  const pid = randomUUID()
  await assertSucceeds(upload(admin, { pid }))
  const path = 'users/owner/ledgers/' + pid
  const row = path + '/rows/profiles_' + pid
  for (const db of [guest, anonymous, user(owner, adminSubject, 'password')]) {
    await assertFails(getDocFromServer(doc(db, path)))
    await assertFails(getDocFromServer(doc(db, row)))
    await assertFails(getDocsFromServer(collection(db, 'users/owner/ledgers')))
    await assertFails(getDocsFromServer(collection(db, path + '/rows')))
    await assertFails(upload(db, { pid, generation: 2 }))
  }
  await assertSucceeds(getDocsFromServer(collection(admin, 'users/owner/ledgers')))
  await assertFails(deleteDoc(doc(admin, path)))
  await assertFails(deleteDoc(doc(admin, row)))
  await assertFails(getDocFromServer(doc(admin, 'users/owner/ledgers/' + randomUUID() + '/rows/orphan')))
})

test('stale generation, replay, standalone rows and mismatched operations cannot commit', async () => {
  const pid = randomUUID()
  const operation = randomUUID()
  await assertSucceeds(upload(admin, { pid, operation }))
  await assertFails(upload(admin, { pid, generation: 1 }))
  await assertFails(upload(admin, { pid, generation: 3 }))
  await assertFails(upload(admin, { pid, generation: 2, operation }))
  await assertFails(upload(admin, { pid, generation: 2, writeProfile: false }))
  await assertFails(upload(admin, { pid, writeHead: false, operation,
    rows: [{ kind: 'accounts', fields: wallet }] }))
  for (const overrides of [{ operation: randomUUID() }, { generation: 1 }, { admin: true }]) {
    await assertFails(upload(admin, { pid, generation: 2, rows: [{ kind: 'accounts', fields: wallet, overrides }] }))
  }
  const unchanged = await getDocFromServer(doc(admin, 'users/owner/ledgers/' + pid))
  assert.equal(unchanged.data().generation, 1)
})

test('reject malformed metadata, inflated permissions, invalid money and foreign profile references', async () => {
  for (const head of [{ count: 0 }, { format: 2 }, { updatedAt: 1 }, { isAdmin: true }]) {
    await assertFails(upload(admin, { head }))
  }
  for (const row of [
    { kind: 'accounts', fields: { ...wallet, opening: 1.5 } },
    { kind: 'accounts', fields: { ...wallet, profileId: randomUUID() } },
    { kind: 'accounts', fields: { ...wallet, role: 'admin' } },
    { kind: 'accounts', fields: wallet, key: 'accounts_' + randomUUID() },
    { kind: 'members', fields: { name: 'A', nameRu: 'A', identityId: 'guest', archivedAt: null } },
    { kind: 'identities', fields: wallet },
    { kind: 'unknown', overrides: { removed: true, data: {} } },
    { kind: 'entries', fields: { ...expense, amount: -1 } },
    { kind: 'entries', fields: { ...expense, note: false } },
    { kind: 'entries', fields: { ...expense, quotes: 'NaN' } },
    { kind: 'entries', fields: { ...expense, currency: 'dollars' } },
    { kind: 'entries', fields: { ...expense, kind: 'TRANSFER', categoryId: null, toAccountId: expense.accountId } }
  ]) await assertFails(upload(admin, { rows: [row] }))
})
