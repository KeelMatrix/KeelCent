import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { randomBytes, randomUUID } from 'node:crypto'
import { readFile } from 'node:fs/promises'
import { assertFails, assertSucceeds, initializeTestEnvironment } from '@firebase/rules-unit-testing'
import {
  collection, deleteDoc, doc, documentId, getDocFromServer, getDocsFromServer, limit, orderBy, query, startAfter,
  serverTimestamp, setDoc, setLogLevel, Timestamp, updateDoc, where, writeBatch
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
  setLogLevel('silent')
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

const pathOf = (pid, uid = owner) => 'users/' + uid + '/ledgers/' + pid
const address = uid => uid + '@example.invalid'
const token = () => randomBytes(32).toString('hex')
const primary = (pid, fields = {}) => ({ ...audit, id: pid, ownerId: actor, name: 'Local household', ...usd, ...fields })
const transaction = (pid, id, fields = {}) => ({ ...audit, id, profileId: pid, ...expense, ...fields })

function upload(db, {
  uid = owner, by = owner, pid = randomUUID(), generation = 1, operation = randomUUID(), head = {},
  profile = {}, writeHead = true, writeProfile = true, rows = []
} = {}) {
  const path = pathOf(pid, uid)
  const ledger = doc(db, path)
  const batch = writeBatch(db)
  if (writeHead) batch.set(ledger, {
    ownerId: uid, generation, operation, updatedAt: serverTimestamp(),
    format: 3, count: rows.length + 1, ...head
  })
  if (writeProfile) batch.set(doc(db, path + '/rows/profiles_' + pid), {
    generation, operation, kind: 'profiles', rowId: pid, removed: false, data: primary(pid, profile)
  })
  for (const { kind, id = randomUUID(), fields, overrides, key, before = null, event = {} } of rows) {
    const row = {
      kind, rowId: id, generation, operation, removed: false,
      data: { ...audit, id, profileId: pid, ...fields },
      ...(kind === 'entries' ? { creator: by } : {}), ...overrides
    }
    batch.set(doc(db, path + '/rows/' + (key ?? kind + '_' + id)), row)
    if (kind === 'entries' && event) batch.set(doc(db, path + '/events/' + operation + '_' + id), {
      entry: id, actor: by, email: address(by), at: serverTimestamp(), before,
      after: row.data, generation, operation, ...event
    })
  }
  return batch.commit()
}

const invitation = (db, code) => doc(db, 'invites/' + code)
const grant = (db, pid, uid = 'guest') => doc(db, pathOf(pid) + '/participants/' + uid)
const joined = (db, pid, uid = 'guest') => doc(db, 'users/' + uid + '/joined/' + pid)
const header = (db, pid) => doc(db, pathOf(pid))
const makeInvite = (pid, overrides) => ({
  owner, profile: pid, email: address('guest'), by: owner, created: serverTimestamp(),
  status: 'pending', ...overrides
})

async function issue(pid, uid = 'guest', db = admin, by = owner) {
  const code = token()
  await assertSucceeds(setDoc(invitation(db, code), makeInvite(pid, { by, email: address(uid) })))
  return code
}

function redeem(db, pid, code, {
  uid = 'guest', participant = {}, reverse = {}, status = 'accepted'
} = {}) {
  const batch = writeBatch(db)
  if (status) batch.update(invitation(db, code), { status })
  if (participant) batch.set(grant(db, pid, uid), {
    uid, email: address(uid), owner, profile: pid, rights: ['VIEW'], active: true,
    payerId: null, token: code, changed: serverTimestamp(), ...participant
  })
  if (reverse) batch.set(joined(db, pid, uid), { owner, profile: pid, ...reverse })
  return batch.commit()
}

function adjust(db, pid, changes, uid = 'guest') {
  return updateDoc(grant(db, pid, uid), { changed: serverTimestamp(), ...changes })
}

async function share(pid, rights = ['VIEW'], db = guest, uid = 'guest') {
  const code = await issue(pid, uid)
  await assertSucceeds(redeem(db, pid, code, { uid }))
  await assertSucceeds(adjust(admin, pid, { rights }, uid))
  return code
}

async function seed(rows = []) {
  const pid = randomUUID()
  await assertSucceeds(upload(admin, { pid, rows }))
  return pid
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
    { kind: 'entries', id: entryId, fields: { ...expense, revision: 2, deletedAt: 42 }, before: transaction(pid, entryId) }
  ] }))
  const changed = await assertSucceeds(getDocsFromServer(query(all, where('generation', '>', 1))))
  assert.equal(changed.size, 2)
  assert.equal((await getDocFromServer(doc(all, 'entries_' + entryId))).data().data.deletedAt, 42)
  await assertFails(upload(admin, { pid, generation: 3, head: { count: rows.length }, rows: [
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
  for (const head of [{ count: 0 }, { format: 1 }, { updatedAt: 1 }, { isAdmin: true }]) {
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

test('only the administrator can delegate and withdraw profile creation by verified email', async () => {
  const ref = (db, who = 'guest') => doc(db, 'creators/' + address(who))
  await assertFails(setDoc(ref(guest), { enabled: true }))
  await assertFails(setDoc(ref(admin), { enabled: true, role: 'admin' }))
  await assertFails(setDoc(ref(admin, 'MixedCase'), { enabled: true }))
  await assertSucceeds(setDoc(ref(admin), { enabled: true }))
  await assertSucceeds(getDocFromServer(ref(guest)))
  await assertFails(getDocFromServer(ref(guest, owner)))
  await assertFails(getDocsFromServer(collection(guest, 'creators')))
  await assertSucceeds(getDocsFromServer(collection(admin, 'creators')))
  const pid = randomUUID()
  await assertSucceeds(upload(guest, { uid: 'guest', pid }))
  await assertFails(getDocFromServer(doc(admin, pathOf(pid, 'guest'))))
  await assertFails(upload(guest, { uid: owner }))
  await assertFails(upload(user('guest', '200', 'google.com', false), { uid: 'guest' }))
  await assertSucceeds(setDoc(ref(admin), { enabled: false }))
  await assertFails(upload(guest, { uid: 'guest' }))
  await assertSucceeds(upload(guest, { uid: 'guest', pid, generation: 2 }))
})

test('invitations are profile scoped, email targeted, non-enumerable and one use', async () => {
  const pid = await seed()
  const code = await issue(pid)
  const unauthorized = user('stranger', '301')
  const fetch = db => getDocFromServer(invitation(db, code))
  await assertSucceeds(fetch(guest))
  await assertSucceeds(fetch(admin))
  await assertSucceeds(getDocFromServer(invitation(guest, token())))
  await assertSucceeds(getDocFromServer(grant(guest, pid)))
  await assertSucceeds(getDocFromServer(joined(guest, pid)))
  for (const db of [anonymous, unauthorized, user('guest', '302', 'password'),
    user('guest', '301', 'google.com', false)]) await assertFails(fetch(db))
  const invites = db => collection(db, 'invites')
  const scoped = db => query(invites(db), where('owner', '==', owner), where('profile', '==', pid))
  await assertFails(getDocsFromServer(invites(admin)))
  await assertFails(getDocsFromServer(invites(guest)))
  await assertFails(getDocsFromServer(scoped(guest)))
  await assertSucceeds(getDocsFromServer(scoped(admin)))
  await assertFails(getDocFromServer(header(guest, pid)))
  await assertFails(getDocsFromServer(collection(guest, pathOf(pid) + '/participants')))
  await assertFails(redeem(unauthorized, pid, code, { uid: 'stranger' }))
  for (const options of [
    { participant: null }, { reverse: null }, { status: null },
    { reverse: { owner: 'other' } }, { participant: { role: 'admin' } },
    { participant: { changed: Timestamp.now() } }, { participant: { rights: ['VIEW', 'CREATE'] } },
    { participant: { uid: owner } }, { participant: { payerId: actor } },
    { participant: { email: address(owner) } }, { participant: { token: token() } }
  ]) await assertFails(redeem(guest, pid, code, options))
  await assertFails(redeem(guest, await seed(), code))
  await assertFails(updateDoc(invitation(guest, code), { status: 'accepted' }))
  await assertFails(updateDoc(invitation(guest, code), { status: 'rejected', by: 'guest' }))
  await assertSucceeds(redeem(guest, pid, code))
  await assertFails(redeem(guest, pid, code))
  await assertFails(updateDoc(invitation(admin, code), { status: 'pending' }))
  await assertFails(deleteDoc(invitation(admin, code)))
  await assertSucceeds(getDocFromServer(header(guest, pid)))
  await assertFails(getDocsFromServer(collection(guest, 'users/owner/ledgers')))
  await assertSucceeds(getDocsFromServer(collection(guest, 'users/guest/joined')))
  await assertFails(getDocFromServer(joined(admin, pid)))
  await assertFails(setDoc(joined(guest, pid), { profile: pid, owner: 'other' }))
})

test('only fresh authorized invitations can be accepted, including after removal', async () => {
  const pid = await seed()
  const newcomer = user('newcomer', '401')
  for (const changes of [{ owner: 'other' }, { by: 'guest' }, { profile: randomUUID() },
    { email: address(owner) }, { email: 'Wrong@EXAMPLE.INVALID' }, { email: 'a@b/c.invalid' },
    { status: 'accepted' }, { created: Timestamp.fromMillis(1) }, { rights: ['CREATE'] }]) {
    await assertFails(setDoc(invitation(admin, token()), makeInvite(pid, changes)))
  }
  await assertFails(setDoc(invitation(admin, 'abcd'), makeInvite(pid)))
  await assertFails(setDoc(invitation(guest, token()), makeInvite(pid, { by: 'guest', email: address('newcomer') })))
  const expired = token()
  await env.withSecurityRulesDisabled(async ctx => {
    await setDoc(invitation(ctx.firestore(), expired), makeInvite(pid, {
      created: Timestamp.fromMillis(Date.now() - 25 * 3600 * 1000)
    }))
  })
  await assertFails(redeem(guest, pid, expired))
  const rejected = await issue(pid)
  await assertFails(updateDoc(invitation(admin, rejected), { status: 'rejected' }))
  await assertSucceeds(updateDoc(invitation(guest, rejected), { status: 'rejected' }))
  await assertFails(redeem(guest, pid, rejected))
  const withdrawn = await issue(pid)
  await assertFails(updateDoc(invitation(guest, withdrawn), { status: 'revoked' }))
  await assertSucceeds(updateDoc(invitation(admin, withdrawn), { status: 'revoked' }))
  await assertFails(redeem(guest, pid, withdrawn))
  const stale = await issue(pid)
  const original = await share(pid, ['VIEW', 'INVITE'])
  const outstanding = await issue(pid, 'newcomer', guest, 'guest')
  await assertFails(redeem(guest, pid, stale))
  await assertSucceeds(adjust(admin, pid, { active: false }))
  await assertFails(redeem(newcomer, pid, outstanding, { uid: 'newcomer' }))
  await assertFails(redeem(guest, pid, stale))
  await assertFails(redeem(guest, pid, original))
  await assertFails(adjust(guest, pid, { active: true }))
  await assertFails(adjust(admin, pid, { active: true }))
  await assertSucceeds(getDocFromServer(grant(guest, pid)))
  await assertFails(getDocFromServer(header(guest, pid)))
  await assertFails(getDocsFromServer(collection(guest, pathOf(pid) + '/rows')))
  await assertFails(getDocsFromServer(collection(guest, pathOf(pid) + '/events')))
  await assertFails(upload(guest, { pid, generation: 2 }))
  const rejoin = await issue(pid)
  await assertSucceeds(redeem(guest, pid, rejoin))
  assert.deepEqual((await getDocFromServer(grant(guest, pid))).data().rights, ['VIEW'])
  await assertSucceeds(adjust(guest, pid, { active: false }))
  await assertFails(getDocFromServer(header(guest, pid)))
})

test('permission updates, removal and payer links enforce separate authority', async () => {
  const member = { kind: 'members', id: expense.payerId,
    fields: { name: 'M', nameRu: 'М', identityId: null, archivedAt: null } }
  const archived = { ...member, id: randomUUID(), fields: { ...member.fields, archivedAt: 1 } }
  const pid = await seed([member, archived])
  const staff = user('staff', '502')
  await share(pid, ['VIEW', 'PERMISSIONS', 'REMOVE', 'CREATE'], staff, 'staff')
  await share(pid)
  await assertFails(adjust(guest, pid, { rights: ['VIEW', 'CREATE'] }))
  await assertFails(adjust(staff, pid, { rights: ['VIEW'] }, 'staff'))
  await assertFails(adjust(staff, pid, { rights: ['VIEW', 'SETTINGS'] }))
  await assertFails(adjust(admin, pid, { rights: ['VIEW', 'VIEW'] }))
  await assertFails(adjust(admin, pid, { rights: ['OWNER'] }))
  await assertFails(adjust(admin, pid, { rights: ['VIEW'], email: address('staff') }))
  await assertFails(adjust(admin, pid, { rights: ['VIEW'], token: token() }))
  await assertFails(adjust(admin, pid, { payerId: member.id, active: false }))
  await assertFails(updateDoc(grant(admin, pid), { rights: ['VIEW', 'PERMISSIONS'] }))
  await assertFails(deleteDoc(grant(admin, pid)))
  await assertSucceeds(adjust(staff, pid, { rights: ['VIEW', 'CREATE'] }))
  await assertFails(adjust(staff, pid, { payerId: member.id }))
  await assertSucceeds(adjust(admin, pid, { rights: ['VIEW', 'SETTINGS'] }))
  await assertFails(adjust(guest, pid, { payerId: randomUUID() }))
  await assertFails(adjust(guest, pid, { payerId: archived.id }))
  await assertSucceeds(adjust(guest, pid, { payerId: member.id }))
  await assertSucceeds(adjust(admin, pid, { payerId: null }))
  await assertFails(adjust(staff, pid, { rights: ['VIEW'] }))
  await assertFails(adjust(staff, pid, { active: false }))
  const pending = await issue(pid)
  await assertSucceeds(updateDoc(invitation(staff, pending), { status: 'revoked' }))
  await assertSucceeds(adjust(admin, pid, { rights: ['INVITE'] }))
  await assertFails(setDoc(invitation(guest, token()), makeInvite(pid, { by: 'guest', email: address('other') })))
  await assertSucceeds(adjust(admin, pid, { rights: [] }))
  await assertFails(getDocsFromServer(collection(guest, pathOf(pid) + '/participants')))
  await assertFails(getDocFromServer(header(guest, pid)))
  await assertFails(getDocsFromServer(collection(guest, pathOf(pid) + '/events')))
  await assertFails(upload(guest, { pid, generation: 2 }))
  await assertSucceeds(adjust(staff, pid, { active: false }))
})

test('financial permissions are independent and a profile save cannot smuggle settings or ownership', async () => {
  const pid = await seed()
  await share(pid)
  const category = { name: 'Cafe', nameRu: 'Кафе', icon: 'DINING', tint: 'DINING', kind: 'EXPENSE',
    archivedAt: null, parentId: null }
  const cases = [
    ['ACCOUNTS', { kind: 'accounts', fields: wallet }],
    ['CATEGORIES', { kind: 'categories', fields: category }],
    ['CATEGORIES', { kind: 'favorites', fields: { categoryId: expense.categoryId, position: 1 } }],
    ['SETTINGS', { kind: 'members', fields: { name: 'X', nameRu: 'X', identityId: null, archivedAt: null } }],
    ['BUDGETS', { kind: 'budgets', fields: { categoryId: expense.categoryId, ...usd, amount: 2000 } }]
  ]
  const save = (generation, options) => upload(guest, { pid, by: 'guest', generation, ...options })
  let generation = 2
  await assertFails(save(generation))
  for (const [right, row] of cases) {
    await adjust(admin, pid, { rights: ['VIEW', 'CREATE'] })
    await assertFails(save(generation, { rows: [row] }))
    await adjust(admin, pid, { rights: ['VIEW', right] })
    await assertFails(save(generation, { profile: { ownerId: randomUUID() } }))
    await assertFails(save(generation, { profile: { deletedAt: 123 } }))
    await assertFails(save(generation, { profile: { createdBy: randomUUID() } }))
    if (right !== 'SETTINGS') await assertFails(save(generation, { profile: { name: 'Renamed' } }))
    await assertSucceeds(save(generation++, {
      rows: [row], profile: { updatedAt: 5, updatedBy: randomUUID(), revision: generation }
    }))
  }
  await adjust(admin, pid, { rights: ['VIEW', 'SETTINGS'] })
  await assertSucceeds(save(generation, { profile: { name: 'Changed' } }))
  await adjust(admin, pid, { rights: ['CREATE', 'SETTINGS'] })
  await assertFails(save(generation + 1, { profile: { name: 'Invisible' } }))
  await assertFails(getDocFromServer(header(guest, pid)))
})

test('immutable history is required for every transaction and cannot be forged, amended or removed', async () => {
  const pid = await seed()
  const id = randomUUID()
  const operation = randomUUID()
  const row = { kind: 'entries', fields: expense, id }
  const commit = changes => upload(admin, { pid, generation: 2, operation, rows: [{ ...row, ...changes }] })
  await assertFails(commit({ overrides: { creator: 'guest' } }))
  for (const event of [null, { actor: 'guest' }, { email: address('guest') }, { at: Timestamp.fromMillis(1) },
    { after: {} }, { before: {} }, { generation: 1 }, { entry: randomUUID() },
    { bypass: true }, { operation: randomUUID() }]) await assertFails(commit({ event }))
  await assertSucceeds(commit({}))
  const path = pathOf(pid) + '/events'
  const first = doc(admin, path + '/' + operation + '_' + id)
  const stored = (await assertSucceeds(getDocFromServer(first))).data()
  assert.equal(stored.before, null)
  assert.deepEqual(stored.after, transaction(pid, id))
  await assertFails(updateDoc(first, { actor: 'other' }))
  await assertFails(deleteDoc(first))
  const forged = randomUUID()
  await assertFails(setDoc(doc(admin, path + '/' + forged + '_' + id), {
    ...stored, operation: forged, at: serverTimestamp()
  }))
  await assertFails(getDocsFromServer(collection(guest, path)))
  const edit = (fields, overrides, event) => upload(admin, { pid, generation: 3, rows: [
    { ...row, fields: { ...expense, revision: 2, ...fields }, before: stored.after, overrides, event }
  ] })
  await assertFails(edit({}, {}, { before: null }))
  await assertFails(edit({}, {}, { before: { ...stored.after, amount: 2 } }))
  await assertFails(edit({ revision: 1 }))
  await assertFails(edit({ createdAt: 7 }))
  await assertFails(edit({ createdBy: randomUUID() }))
  await assertFails(edit({}, { creator: 'guest' }))
  await assertFails(edit({ deletedAt: 45, amount: 2 }))
  await assertFails(edit({}, { removed: true, data: {} }))
  await assertSucceeds(edit({ amount: 1034 }))
  const events = await assertSucceeds(getDocsFromServer(query(collection(admin, path), where('entry', '==', id))))
  assert.equal(events.size, 2)
  assert.deepEqual(events.docs.find(d => d.data().generation === 3).data().before, stored.after)
})

test('own and others transaction rights use immutable Firebase attribution independently of payer', async () => {
  const pid = await seed()
  const id = randomUUID()
  await share(pid, ['VIEW', 'CREATE'])
  const creation = (extra = {}) => upload(guest, { pid, generation: 2, by: 'guest',
    rows: [{ kind: 'entries', fields: expense, id, ...extra }] })
  await assertFails(creation({ overrides: { creator: owner } }))
  await assertFails(creation({ fields: { ...expense, deletedAt: 1 } }))
  await assertSucceeds(creation())
  const otherId = randomUUID()
  await assertSucceeds(upload(admin, { pid, generation: 3,
    rows: [{ kind: 'entries', fields: expense, id: otherId }] }))
  let generation = 4
  for (const [which, creator, target, wrong] of [
    [id, 'guest', 'OWN', 'OTHERS'], [otherId, owner, 'OTHERS', 'OWN']
  ]) {
    let before = transaction(pid, which)
    for (const [verb, fields] of [
      ['EDIT', { amount: 34, updatedBy: randomUUID() }], ['DELETE', { deletedAt: 7 }], ['RESTORE', { deletedAt: null }]
    ]) {
      const next = { ...before, ...fields, revision: before.revision + 1 }
      const save = (data = next, author = creator) => upload(guest, { pid, generation, by: 'guest',
        rows: [{ kind: 'entries', id: which, before, fields: data, overrides: { creator: author } }] })
      await adjust(admin, pid, { rights: ['VIEW', verb + '_' + wrong] })
      await assertFails(save())
      await assertFails(save(next, creator === owner ? 'guest' : owner))
      await adjust(admin, pid, { rights: ['VIEW', verb + '_' + target] })
      if (verb !== 'EDIT') await assertFails(save({ ...next, note: 'Smuggled edit' }))
      await assertSucceeds(save())
      before = next
      generation++
    }
  }
  const events = await getDocsFromServer(collection(guest, pathOf(pid) + '/events'))
  assert.equal(events.size, 8)
  assert.equal(events.docs.filter(doc => doc.data().actor === 'guest').length, 7)
})

test('legacy owner rows without creator upgrade with protected attribution', async () => {
  const pid = await seed()
  const id = randomUUID()
  const before = transaction(pid, id)
  await env.withSecurityRulesDisabled(async ctx => {
    const db = ctx.firestore()
    const ref = header(db, pid)
    const prior = (await getDocFromServer(ref)).data()
    await updateDoc(ref, { format: 1, count: 2 })
    await setDoc(doc(db, pathOf(pid) + '/rows/entries_' + id), {
      generation: 1, operation: prior.operation, kind: 'entries', rowId: id, removed: false, data: before
    })
  })
  await share(pid, ['VIEW', 'EDIT_OWN'])
  const change = creator => upload(guest, { pid, by: 'guest', generation: 2,
    rows: [{ kind: 'entries', id, fields: { ...expense, amount: 6, revision: 2 }, before, overrides: { creator } }] })
  await assertFails(change('guest'))
  await assertFails(change(owner))
  await adjust(admin, pid, { rights: ['VIEW', 'EDIT_OTHERS'] })
  await assertSucceeds(change(owner))
})

test('three entries, mixed financial rows and all events commit atomically for a delegate', async () => {
  const pid = await seed()
  await share(pid, ['VIEW', 'CREATE', 'EDIT_OWN', 'ACCOUNTS', 'BUDGETS'])
  const rows = Array.from({ length: 3 }, () => ({ kind: 'entries', id: randomUUID(), fields: expense }))
  const account = { kind: 'accounts', id: expense.accountId, fields: wallet }
  const budget = { kind: 'budgets', fields: { categoryId: expense.categoryId, amount: 3000, ...usd } }
  await assertSucceeds(upload(guest, { pid, generation: 2, by: 'guest', rows: [...rows, account, budget] }))
  for (const change of [{ currency: 'EUR' }, { scale: 3 }, { createdAt: 9 }]) {
    await assertFails(upload(guest, { pid, generation: 3, by: 'guest', head: { count: 6 },
      rows: [{ ...account, fields: { ...wallet, revision: 2, ...change } }] }))
  }
  const edits = rows.map(row => ({
    ...row, before: transaction(pid, row.id), fields: { ...expense, revision: 2, note: 'New' }
  }))
  await assertSucceeds(upload(guest, { pid, generation: 3, by: 'guest', head: { count: 6 },
    rows: [...edits, { ...account, fields: { ...wallet, name: 'Wallet', revision: 2 } }] }))
  assert.equal((await getDocsFromServer(collection(guest, pathOf(pid) + '/events'))).size, 6)
})

test('no financial row can be erased by a client removal marker', async () => {
  const row = { kind: 'accounts', id: expense.accountId, fields: wallet }
  const pid = await seed([row])
  const overrides = { removed: true, data: {} }
  await assertFails(upload(admin, { pid, generation: 2, rows: [{ ...row, overrides }] }))
  for (const kind of ['accounts', 'members', 'budgets', 'categories', 'favorites', 'entries']) {
    await assertFails(upload(admin, { pid, generation: 2, rows: [{ kind, overrides }] }))
  }
  assert.equal((await getDocFromServer(header(admin, pid))).data().generation, 1)
})

test('loss of VIEW disables all delegated authority except leaving with no stale rejoin', async () => {
  const pid = await seed()
  const staff = user('staff', '602')
  await share(pid, [], staff, 'staff')
  await share(pid, ['VIEW', 'INVITE', 'REMOVE', 'PERMISSIONS', 'SETTINGS'])
  const pending = await issue(pid)
  const byGuest = await issue(pid, 'newcomer', guest, 'guest')
  await adjust(admin, pid, { rights: ['INVITE', 'REMOVE', 'PERMISSIONS', 'SETTINGS'] })
  await assertFails(redeem(user('newcomer', '603'), pid, byGuest, { uid: 'newcomer' }))
  await assertFails(adjust(guest, pid, { active: false }, 'staff'))
  await assertFails(adjust(guest, pid, { rights: ['SETTINGS'] }, 'staff'))
  await assertFails(adjust(guest, pid, { payerId: null }))
  await assertFails(updateDoc(invitation(guest, byGuest), { status: 'revoked' }))
  await assertFails(getDocFromServer(grant(guest, pid, 'staff')))
  await assertFails(getDocsFromServer(collection(guest, pathOf(pid) + '/participants')))
  await assertSucceeds(getDocFromServer(grant(guest, pid)))
  await assertSucceeds(adjust(guest, pid, { active: false }))
  await assertFails(redeem(guest, pid, pending))
  await assertSucceeds(redeem(guest, pid, await issue(pid)))
})

const schedule = () => {
  const { toAccountId, ...template } = expense
  return {
    ...template, frequency: 'MONTHLY', interval: 1, weekdays: '', monthDays: '1,31',
    countLimit: 5, endDay: null, paused: false, effectiveDay: template.localDay
  }
}

test('schedules, posted transactions and skips enforce independent member permissions', async () => {
  const pid = await seed()
  const id = randomUUID(), key = randomUUID()
  const series = { kind: 'schedules', id, fields: schedule() }
  const generated = { kind: 'entries', id: key, fields: { ...expense, scheduleId: id, scheduledDay: 20000 } }
  const skipped = { kind: 'skips', id: key, fields: { scheduleId: id, localDay: 20000 } }
  const send = (generation, ...rows) => upload(guest, { pid, generation, rows, by: 'guest' })
  await share(pid, ['VIEW', 'CREATE'])
  await assertFails(send(2, series))
  await assertFails(send(2, generated))
  await assertSucceeds(adjust(admin, pid, { rights: ['VIEW','CREATE','RECURRING'] }))
  await assertFails(send(2, { ...series, fields: { ...schedule(), interval: 0 } }))
  await assertFails(send(2, { ...series, fields: { ...schedule(), endDay: 20123 } }))
  await assertFails(send(2, generated))
  await assertSucceeds(send(2, series))
  await assertFails(send(3, skipped, generated))
  await assertSucceeds(send(3, skipped))
  await assertFails(send(4, generated))
  const posted = { ...generated, id: randomUUID(), fields: { ...generated.fields, scheduledDay: 20030 } }
  await assertSucceeds(send(4, posted))
  await assertFails(send(5, { ...skipped, id: posted.id }))
  await assertSucceeds(adjust(admin, pid, { rights: ['VIEW','RECURRING'] }))
  await assertFails(send(5, { ...generated, id: randomUUID() }))
  await assertSucceeds(send(5, { ...series, fields: { ...schedule(), paused: true, revision: 2 } }))
  await assertSucceeds(adjust(admin, pid, { rights: ['VIEW','CREATE'] }))
  await assertFails(send(6, { ...series, fields: { ...schedule(), revision: 3 } }))
  await assertFails(send(6, { ...skipped, id: randomUUID() }))
})

test('a shared generator can commit two receipts once, and cannot reassign their dates', async () => {
  const scheduleId = randomUUID()
  const pid = await seed([{ kind: 'schedules', id: scheduleId, fields: schedule() }])
  await share(pid, ['VIEW','CREATE','RECURRING','EDIT_OWN'])
  const rows = [20000, 20030].map(scheduledDay => ({
    kind: 'entries', id: randomUUID(), fields: { ...expense, scheduleId, scheduledDay, localDay: scheduledDay }
  }))
  await assertSucceeds(upload(guest, { pid, by: 'guest', generation: 2, rows }))
  await assertFails(upload(admin, { pid, generation: 2, rows }))
  const first = rows[0]
  const edited = { ...first, before: transaction(pid, first.id, first.fields),
    fields: { ...first.fields, scheduledDay: 20001, revision: 2 } }
  await assertFails(upload(guest, { pid, generation: 3, by: 'guest', rows: [edited] }))
  await assertSucceeds(upload(guest, { pid, generation: 3, by: 'guest', rows: [
    { ...edited, fields: { ...first.fields, localDay: 20001, revision: 2 } }
  ] }))
})

test('rate provenance and budget versions require valid shapes and authorization', async () => {
  const pid = await seed()
  const id = randomUUID()
  const fields = { ...usd, categoryId: null, seriesId: id, version: 1, amount: 10000, period: 'WEEKLY',
    startDay: 20100, endDay: 20106, repeating: true, rollover: true }
  const plan = { kind: 'plans', id, fields }
  await share(pid, ['VIEW','CREATE'])
  const send = (generation, ...rows) => upload(guest, { pid, generation, rows, by: 'guest' })
  await assertFails(send(2, plan))
  const quote = quotes => ({ kind: 'entries', fields: { ...expense, quotes } })
  await assertFails(send(2, quote('EUR:2:945::F:2026-03-01')))
  await assertFails(send(2, quote('EUR:2:945:0.9:unknown:2026-03-01')))
  await assertSucceeds(send(2, quote('EUR:2:945:0.9:F:2026-03-01')))
  await assertSucceeds(adjust(admin, pid, { rights: ['VIEW','BUDGETS'] }))
  await assertFails(send(3, { ...plan, fields: { ...fields, endDay: 20000 } }))
  await assertFails(send(3, { ...plan, fields: { ...fields, repeating: false } }))
  await assertSucceeds(send(3, plan))
  await assertFails(send(4, { ...plan, fields: { ...fields, seriesId: randomUUID(), revision: 2 } }))
})

test('two simultaneous redemptions create exactly one membership and cannot be replayed', async () => {
  const pid = await seed()
  const code = await issue(pid)
  const attempts = await Promise.allSettled([redeem(guest, pid, code), redeem(guest, pid, code)])
  assert.equal(attempts.filter(it => it.status === 'fulfilled').length, 1)
  assert.equal(attempts.find(it => it.status === 'rejected').reason.code, 'permission-denied')
  await assertSucceeds(adjust(admin, pid, { active: false }))
  await assertFails(redeem(guest, pid, code))
  await assertFails(getDocFromServer(header(guest, pid)))
})

test('EXPORT cannot grant read access, writes, delegation or access to a second workspace', async () => {
  const pid = await seed([{ kind: 'accounts', fields: wallet }])
  const other = await seed()
  await share(pid, ['VIEW', 'EXPORT'])
  await assertSucceeds(getDocFromServer(header(guest, pid)))
  await assertFails(getDocFromServer(header(guest, other)))
  await assertFails(adjust(guest, pid, { rights: ['VIEW', 'ACCESS', 'PERMISSIONS'] }))
  await assertFails(upload(guest, { pid, generation: 2, by: 'guest' }))
  await assertSucceeds(adjust(admin, pid, { rights: ['EXPORT'] }))
  await assertFails(getDocFromServer(header(guest, pid)))
  for (const key of ['events', 'rows']) {
    await assertFails(getDocsFromServer(collection(guest, pathOf(pid) + '/' + key)))
  }
})

const postings = count => Array.from({ length: count }, (_, i) => ({
  kind: 'entries', id: randomUUID(), fields: {
    ...expense, accountId: randomUUID(), payerId: randomUUID(), categoryId: randomUUID(),
    ...(i % 2 === 0 ? { kind: 'TRANSFER', categoryId: null, toAccountId: randomUUID() } : {})
  }
}))

test('maximum planned metadata plus ordinary receipt batch fits rules access budgets', async () => {
  const pid = await seed()
  await share(pid, ['VIEW', 'CREATE', 'EDIT_OWN', 'ACCOUNTS'])
  const rows = Array.from({ length: 64 }, () => ({ kind: 'accounts', fields: wallet }))
  const added = postings(4)
  rows.push(...added)
  await assertSucceeds(upload(guest, { pid, by: 'guest', generation: 2, rows }))
  const events = await getDocsFromServer(collection(admin, pathOf(pid) + '/events'))
  const head = await getDocFromServer(header(admin, pid))
  assert.equal(events.size, added.length)
  for (const receipt of events.docs) {
    assert.equal(receipt.data().before, null)
    assert.equal(receipt.data().operation, head.data().operation)
    assert.ok(receipt.data().at.isEqual(head.data().updatedAt))
  }
  const edits = added.map(row => ({ ...row, fields: { ...row.fields, revision: 2, note: 'Edited' } }))
  // A blind create for a previously committed ID cannot claim a null before-image, even with EDIT_OWN.
  await assertFails(upload(guest, { pid, by: 'guest', generation: 3, rows: edits }))
  edits.forEach((row, i) => { row.before = transaction(pid, row.id, added[i].fields) })
  await assertSucceeds(upload(guest, { pid, by: 'guest', generation: 3, rows: edits }))
})

test('initial staged batch fits the rule budget and requires distinct immutable receipts', async () => {
  const pid = randomUUID()
  const rows = Array.from({ length: 64 }, () => ({ kind: 'accounts', fields: wallet }))
  rows.push(...postings(4))
  const head = { count: 2147483647 }
  await assertFails(upload(admin, { pid, head, rows: rows.map((r, i) => i === 66 ? { ...r, event: null } : r) }))
  await assertSucceeds(upload(admin, { pid, head, rows }))
  await assertSucceeds(upload(admin, { pid, generation: 2, head: { count: rows.length + 1 } }))
})

test('delegated owner can stage an initial batch and continue with five distinct new postings', async () => {
  const pid = randomUUID()
  const rows = Array.from({ length: 64 }, () => ({ kind: 'accounts', fields: wallet }))
  rows.push(...postings(4))
  const initial = { uid: 'guest', by: 'guest', pid, head: { count: 2147483647 } }
  await assertSucceeds(setDoc(doc(admin, 'creators/' + address('guest')), { enabled: true }))
  await assertSucceeds(upload(guest, { ...initial, rows }))
  await assertSucceeds(upload(guest, { ...initial, generation: 2, rows: postings(5) }))
  await assertSucceeds(upload(guest, { ...initial, generation: 3, rows: postings(5), head: { count: 79 } }))
  const events = await getDocsFromServer(collection(guest, pathOf(pid, 'guest') + '/events'))
  assert.equal(events.size, 14)
  for (const receipt of events.docs) {
    assert.equal(receipt.data().actor, 'guest')
    assert.equal(receipt.data().before, null)
    assert.ok(receipt.data().at.isEqual(events.docs.find(d =>
      d.data().generation === receipt.data().generation).data().at))
  }
})

test('bounded cursor pages survive ties, a concurrent update and revocation', async () => {
  const initial = Array.from({ length: 3 }, () => ({ kind: 'entries', id: randomUUID(), fields: expense }))
  const pid = await seed(initial)
  await share(pid)
  function page(table, from, through, after) {
    const bounds = [where('generation', '>', from), where('generation', '<=', through),
      orderBy('generation'), orderBy(documentId())]
    if (after) bounds.push(startAfter(after.data().generation, after.id))
    return getDocsFromServer(query(collection(guest, pathOf(pid) + '/' + table), ...bounds, limit(2)))
  }
  const rows = await assertSucceeds(page('rows', 0, 1))
  const events = await assertSucceeds(page('events', 0, 1))
  assert.equal(rows.size, 2)
  assert.equal(events.size, 2)
  const id = rows.docs[0].data().rowId
  await assertSucceeds(upload(admin, { pid, generation: 2, head: { count: 4 }, rows: [{
    kind: 'entries', id, fields: { ...expense, revision: 2, amount: 101 }, before: transaction(pid, id)
  }] }))
  for (const [table, first, expected, newCount] of [['rows', rows, 3, 2], ['events', events, 3, 1]]) {
    const more = await assertSucceeds(page(table, 0, 1, first.docs.at(-1)))
    assert.equal(new Set([...first.docs, ...more.docs].map(d => d.id)).size, expected)
    const delta = await assertSucceeds(page(table, 1, 2))
    assert.equal(delta.size, newCount)
    assert.ok(delta.docs.some(d => (d.data().entry ?? d.data().rowId) === id))
  }
  await assertSucceeds(adjust(admin, pid, { active: false }))
  await assertFails(page('rows', 0, 2, rows.docs.at(-1)))
  await assertFails(page('events', 0, 2, events.docs.at(-1)))
  await assertFails(getDocFromServer(header(guest, pid)))
})

test('archival uses archivedAt and cannot be replaced by a financial tombstone', async () => {
  const pid = await seed()
  await share(pid, ['VIEW', 'ACCOUNTS', 'CATEGORIES', 'SETTINGS'])
  for (const row of [
    { kind: 'accounts', fields: wallet },
    { kind: 'members', fields: { name: 'Guest', nameRu: 'Гость', identityId: null, archivedAt: null } },
    { kind: 'categories', fields: { name: 'Meals', nameRu: 'Еда', kind: 'EXPENSE', parentId: null,
      icon: 'DINING', tint: 'DINING', archivedAt: null } }
  ]) {
    await assertFails(upload(guest, { pid, by: 'guest', generation: 2,
      rows: [{ ...row, fields: { ...row.fields, deletedAt: 42 } }] }))
  }
  await assertSucceeds(upload(guest, { pid, by: 'guest', generation: 2,
    rows: [{ kind: 'accounts', fields: { ...wallet, archivedAt: 42 } }] }))
})

test('only an owner can stage and finish an initial ledger and completed profiles cannot be hidden', async () => {
  const pid = randomUUID()
  const head = { count: 2147483647 }
  await assertFails(upload(admin, { pid, head: { count: 2147483648 } }))
  await assertSucceeds(upload(admin, { pid, head }))
  await assertSucceeds(upload(admin, { pid, generation: 2, head }))
  await share(pid, ['VIEW', 'SETTINGS'])
  await assertFails(upload(guest, { pid, by: 'guest', generation: 3 }))
  await assertSucceeds(upload(admin, { pid, generation: 3 }))
  await assertFails(upload(guest, { pid, by: 'guest', generation: 4, head }))
  await assertFails(upload(admin, { pid, generation: 4, head }))
})
