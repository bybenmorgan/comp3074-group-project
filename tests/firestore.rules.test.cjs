const { readFileSync } = require('node:fs');
const { resolve } = require('node:path');
const { initializeTestEnvironment, assertFails, assertSucceeds } = require('@firebase/rules-unit-testing');
const { doc, setDoc, getDoc, updateDoc, deleteDoc, deleteField, arrayUnion, arrayRemove,
  collection, getDocs, query, where, writeBatch, runTransaction, serverTimestamp,
  Timestamp, orderBy, limit } = require('firebase/firestore');
const assert = require('node:assert/strict');

// refuse to run unless emulators:exec provides a local Firestore endpoint
if (!/^127\.0\.0\.1:\d+$/.test(process.env.FIRESTORE_EMULATOR_HOST || '')) {
  throw new Error('Run with the local Firestore emulator, never a live project.');
}

async function main() {
  const env = await initializeTestEnvironment({
    projectId: 'demo-household-review',
    firestore: { rules: readFileSync(resolve(__dirname, '../firestore.rules'), 'utf8') }
  });
  let checks = 0;
  async function allowed(task) { await assertSucceeds(task); checks++; }
  async function denied(task) { await assertFails(task); checks++; }
  try {
    await env.clearFirestore();
    const alice = env.authenticatedContext('alice', { email: 'alice@example.com' }).firestore();
    const bob = env.authenticatedContext('bob', { email: 'bob@example.com' }).firestore();
    const eve = env.authenticatedContext('eve', { email: 'eve@example.com' }).firestore();
    const guest = env.unauthenticatedContext().firestore();
    const code = 'aB0123456789CDefGHiJ';
    const second = '12345678901234567890';
    const path = `households/${code}`;
    const home = db => doc(db, path);
    const user = (db, uid) => doc(db, `users/${uid}`);
    const member = (db, uid) => doc(db, `${path}/members/${uid}`);
    const details = { name: 'Home', hasPet: false, petName: '', memberUids: ['alice'], creatorUid: 'alice' };

    assert.equal((await getDoc(user(alice, 'alice'))).exists(), false);
    checks++;

    await allowed(runTransaction(alice, async tx => {
      await tx.get(user(alice, 'alice'));
      tx.set(home(alice), details);
      tx.set(user(alice, 'alice'), { activeHouseholdId: code });
      tx.set(member(alice, 'alice'), { label: 'alice@example.com' });
    }));
    await allowed(getDoc(home(alice)));
    assert.equal((await getDoc(home(alice))).data().creatorUid, 'alice');
    assert.equal((await getDoc(user(alice, 'alice'))).data().displayName, undefined);
    checks++;
    const { creatorUid, ...legacyDetails } = details;
    await denied(setDoc(doc(alice, `households/${second}`), legacyDetails));
    await denied(setDoc(doc(alice, `households/${second}`), { ...details, creatorUid: 'bob' }));
    await denied(setDoc(doc(alice, `households/${second}`), { ...details, creatorUid: null }));
    await denied(updateDoc(home(alice), { creatorUid: 'bob' }));
    await denied(updateDoc(home(alice), { creatorUid: deleteField() }));
    await denied(getDoc(home(guest)));
    await denied(getDoc(home(eve)));
    await denied(getDocs(collection(eve, 'households')));
    await denied(getDocs(query(collection(eve, 'households'), where('memberUids', 'array-contains', 'alice'))));
    await denied(getDocs(collection(alice, 'households')));
    await allowed(getDocs(query(collection(alice, 'households'), where('memberUids', 'array-contains', 'alice'))));
    await denied(setDoc(doc(eve, `households/${second}`), { ...details, memberUids: ['eve', 'alice'] }));
    await denied(setDoc(doc(eve, 'households/short-code'), { ...details, memberUids: ['eve'] }));
    await denied(updateDoc(home(eve), { name: 'Stolen' }));
    await denied(updateDoc(home(eve), { memberUids: ['eve'] }));
    await denied(updateDoc(home(eve), { memberUids: arrayUnion('eve', 'bob') }));
    await denied(updateDoc(home(eve), { memberUids: arrayUnion('eve'), hasPet: true }));
    await denied(updateDoc(home(alice), { memberUids: arrayUnion('bob') }));
    await denied(updateDoc(home(alice), { memberUids: arrayRemove('alice'), hasPet: true }));
    await denied(setDoc(user(eve, 'alice'), { activeHouseholdId: null }));
    await denied(getDoc(user(bob, 'alice')));
    await denied(setDoc(user(eve, 'eve'), { activeHouseholdId: code }));
    await denied(setDoc(user(alice, 'alice'), { activeHouseholdId: code, role: 'admin' }));
    await allowed(getDoc(member(alice, 'alice')));
    await denied(getDoc(member(eve, 'alice')));
    await denied(getDocs(collection(eve, `${path}/members`)));
    await denied(getDoc(member(guest, 'alice')));
    await denied(setDoc(member(eve, 'eve'), { label: 'eve@example.com' }));
    await denied(setDoc(member(guest, 'guest'), { label: 'guest@example.com' }));
    await denied(setDoc(member(alice, 'bob'), { label: 'bob@example.com' }));
    await denied(setDoc(member(alice, 'alice'), {}));
    await denied(setDoc(member(alice, 'alice'), { label: null }));
    await denied(setDoc(member(alice, 'alice'), { label: 123 }));
    await denied(setDoc(member(alice, 'alice'), { label: '' }));
    await denied(setDoc(member(alice, 'alice'), { label: 'other@example.com' }));
    await denied(setDoc(member(alice, 'alice'), { label: 'alice@example.com', uid: 'alice' }));
    await denied(deleteDoc(member(alice, 'alice')));
    await denied(setDoc(doc(alice, `${path}/members/alice/nested/bypass`), { label: 'Bypass' }));

    const badJoin = writeBatch(bob);
    badJoin.update(home(bob), { memberUids: arrayUnion('bob') });
    badJoin.set(member(bob, 'alice'), { label: 'bob@example.com' });
    await denied(badJoin.commit());
    await allowed(runTransaction(bob, async tx => {
      await tx.get(user(bob, 'bob'));
      tx.update(home(bob), { memberUids: arrayUnion('bob') });
      tx.set(user(bob, 'bob'), { activeHouseholdId: code });
      tx.set(member(bob, 'bob'), { label: 'bob@example.com' });
    }));
    await allowed(getDocs(collection(bob, `${path}/members`)));
    await allowed(getDoc(member(bob, 'alice')));
    await allowed(updateDoc(member(bob, 'bob'), { label: 'bob@example.com' }));
    await denied(updateDoc(member(bob, 'alice'), { label: 'bob@example.com' }));
    await denied(setDoc(member(bob, 'alice'), { label: 'alice@example.com' }));
    await denied(deleteDoc(member(bob, 'alice')));
    assert.equal((await getDoc(member(bob, 'alice'))).data().label, 'alice@example.com');
    checks++;
    await allowed(getDoc(home(bob)));
    assert.deepEqual((await getDoc(home(bob))).data().memberUids, ['alice', 'bob']);
    checks++;
    await denied(updateDoc(home(bob), { memberUids: arrayRemove('alice') }));
    await denied(updateDoc(home(bob), { creatorUid: 'bob' }));
    await denied(updateDoc(home(bob), { creatorUid: deleteField() }));
    await denied(updateDoc(doc(eve, 'households/ZZZZZZZZZZZZZZZZZZZZ'), { memberUids: arrayUnion('eve') }));
    await allowed(updateDoc(home(bob), { hasPet: true, petName: 'Milo' }));
    await denied(updateDoc(home(bob), { petName: 'a'.repeat(81) }));
    await denied(updateDoc(home(bob), { hasPet: 'yes' }));
    await denied(deleteDoc(home(alice)));

    const expense = (db, id = 'expense-1') => doc(db, `${path}/expenses/${id}`);
    const expenseData = () => ({ description: 'Dinner', amountCents: 1001,
      payerUid: 'bob', payerLabel: 'bob@example.com', participantUids: ['alice', 'bob'],
      creatorUid: 'alice', date: serverTimestamp(), due: Timestamp.fromMillis(Date.UTC(2026, 10, 15)) });
    await allowed(setDoc(expense(alice), expenseData()));
    await allowed(getDoc(expense(bob)));
    await allowed(getDocs(query(collection(alice, `${path}/expenses`), orderBy('date', 'desc'))));
    await denied(getDoc(expense(eve)));
    await denied(getDocs(collection(eve, `${path}/expenses`)));
    await denied(getDoc(expense(guest)));
    await denied(getDocs(collection(guest, `${path}/expenses`)));
    await denied(setDoc(expense(eve, 'outsider'), { ...expenseData(), creatorUid: 'eve' }));
    await denied(setDoc(expense(guest, 'guest'), expenseData()));
    const invalidExpenses = [
      { description: '' }, { description: ' \n\t' }, { description: 'x'.repeat(121) },
      { description: 123 }, { amountCents: 0 }, { amountCents: -1 }, { amountCents: 1.5 },
      { amountCents: '100' }, { amountCents: 1000000000 }, { payerUid: 'eve' },
      { payerUid: null }, { payerLabel: '' }, { payerLabel: 4 }, { payerLabel: 'Forged' },
      { payerLabel: 'x'.repeat(321) }, { creatorUid: 'bob' }, { creatorUid: null },
      { participantUids: [] }, { participantUids: ['alice'] },
      { participantUids: ['alice', 'bob', 'eve'] }, { participantUids: ['alice', 'bob', 'bob'] },
      { participantUids: 'alice,bob' }, { participantUids: ['alice', 123] },
      { date: Timestamp.fromMillis(1) }, { date: 'today' }, { date: null },
      { due: 'Nov 15' }, { due: null }, { due: 1 }, { extra: true }
    ];
    for (const [i, change] of invalidExpenses.entries()) {
      await denied(setDoc(expense(alice, `invalid-${i}`), { ...expenseData(), ...change }));
    }
    for (const key of Object.keys(expenseData()).filter(key => key !== 'due')) {
      const data = expenseData();
      delete data[key];
      await denied(setDoc(expense(alice, `missing-${key}`), data));
    }
    await denied(updateDoc(expense(alice), { amountCents: 2000 }));
    await denied(setDoc(expense(alice), expenseData()));
    await denied(deleteDoc(expense(bob)));
    await denied(setDoc(doc(alice, `${path}/expenses/expense-1/nested/bypass`), { any: true }));
    await denied(getDoc(doc(alice, `${path}/expenses/expense-1/nested/bypass`)));
    await allowed(runTransaction(alice, async tx => {
      if (!(await tx.get(expense(alice, 'retry'))).exists()) tx.set(expense(alice, 'retry'), expenseData());
    }));
    await allowed(runTransaction(alice, async tx => {
      if (!(await tx.get(expense(alice, 'retry'))).exists()) tx.set(expense(alice, 'retry'), expenseData());
    }));
    assert.equal((await getDocs(collection(alice, `${path}/expenses`))).size, 2);
    checks++;
    await allowed(setDoc(expense(alice, 'alice-paid'), { ...expenseData(),
      payerUid: 'alice', payerLabel: 'alice@example.com' }));
    const historyQuery = await getDocs(query(collection(alice, `${path}/expenses`), orderBy('date', 'desc')));
    assert.equal(historyQuery.docs[0].id, 'alice-paid');
    assert.equal(historyQuery.docs[0].data().creatorUid, 'alice');
    assert.equal(historyQuery.docs[0].data().date instanceof Timestamp, true);
    checks++;

    const oldClientExpense = expenseData();
    delete oldClientExpense.due;
    await allowed(setDoc(expense(alice, 'old-client'), oldClientExpense));

    const feature = db => doc(db, `${path}/chores/chore-1`);
    await env.withSecurityRulesDisabled(async context => {
      await setDoc(feature(context.firestore()), { title: 'Sweep', assignee: 'Assigned to Bob', due: 'Today' });
    });
    await allowed(getDoc(feature(bob)));
    await allowed(updateDoc(feature(bob), { done: true }));
    await allowed(updateDoc(feature(alice), { done: false }));
    assert.equal((await getDoc(feature(alice))).data().due, 'Today');
    checks++;
    await denied(updateDoc(feature(alice), { assignee: 'Someone else' }));
    const chore = (db, id) => doc(db, `${path}/chores/${id}`);
    const choreData = (repeat = 'none') => ({ title: 'Wash dishes', assigneeUid: 'bob',
      assigneeLabel: 'bob@example.com', dueDate: Timestamp.fromMillis(Date.UTC(2026, 11, 5)),
      repeat, occurrence: 0, done: false, createdAt: serverTimestamp() });
    await allowed(setDoc(chore(alice, 'one-time'), choreData()));
    await allowed(updateDoc(chore(bob, 'one-time'), { done: true }));
    await allowed(updateDoc(chore(alice, 'one-time'), { done: false }));
    await denied(updateDoc(chore(alice, 'one-time'), { repeat: 'daily' }));
    await denied(deleteDoc(chore(alice, 'one-time')));
    await denied(setDoc(chore(eve, 'outsider'), choreData()));
    await denied(setDoc(chore(guest, 'guest'), choreData()));
    await denied(getDoc(chore(eve, 'one-time')));
    await denied(getDocs(collection(eve, `${path}/chores`)));
    await denied(getDoc(chore(guest, 'one-time')));
    await denied(setDoc(doc(alice, `${path}/chores/one-time/nested/bypass`), { any: true }));
    await denied(getDoc(doc(alice, `${path}/chores/one-time/nested/bypass`)));
    const invalidChores = [{ title: '' }, { title: ' \n\t' }, { title: 'x'.repeat(121) }, { title: 5 },
      { assigneeUid: '' }, { assigneeUid: 'eve' }, { assigneeUid: null },
      { assigneeLabel: 'Forged' }, { assigneeLabel: '' }, { assigneeLabel: 5 },
      { dueDate: 'Today' }, { dueDate: null }, { dueDate: Timestamp.fromMillis(1) },
      { dueDate: new Timestamp(Date.UTC(2026, 11, 5) / 1000, 1000) },
      { repeat: 'monthly' }, { repeat: null }, { occurrence: 1 }, { occurrence: 0.5 },
      { done: true }, { done: null }, { createdAt: Timestamp.fromMillis(1) }, { extra: true }];
    for (const [index, change] of invalidChores.entries()) {
      await denied(setDoc(chore(alice, `invalid-${index}`), { ...choreData(), ...change }));
    }
    for (const key of Object.keys(choreData())) {
      const data = choreData();
      delete data[key];
      await denied(setDoc(chore(alice, `missing-${key}`), data));
    }
    async function completeChore(db, id, expectedOccurrence) {
      await runTransaction(db, async tx => {
        await tx.get(home(db));
        const record = chore(db, id);
        const before = (await tx.get(record)).data();
        if (before.occurrence !== expectedOccurrence) return;
        tx.update(record, { done: false, occurrence: expectedOccurrence + 1,
          dueDate: Timestamp.fromMillis(before.dueDate.toMillis() + (before.repeat === 'daily' ? 1 : 7) * 86400000) });
      });
    }
    await allowed(setDoc(chore(alice, 'alice-assigned'), { ...choreData('daily'),
      assigneeUid: 'alice', assigneeLabel: 'alice@example.com' }));
    for (const repeat of ['daily', 'weekly']) {
      await allowed(setDoc(chore(alice, repeat), choreData(repeat)));
      await denied(updateDoc(chore(alice, repeat), { done: true }));
      await denied(updateDoc(chore(alice, repeat), { occurrence: 1 }));
      await denied(updateDoc(chore(alice, repeat), { dueDate: Timestamp.fromMillis(Date.UTC(2026, 11, 6)) }));
      await denied(updateDoc(chore(alice, repeat), { occurrence: 2,
        dueDate: Timestamp.fromMillis(Date.UTC(2026, 11, 5 + (repeat === 'daily' ? 2 : 14))) }));
      const completions = await Promise.allSettled([
        completeChore(alice, repeat, 0), completeChore(bob, repeat, 0)
      ]);
      for (const [index, result] of completions.entries()) {
        if (result.status === 'rejected') {
          assert.ok(['aborted', 'permission-denied'].includes(result.reason.code));
          await allowed(completeChore(index === 0 ? alice : bob, repeat, 0));
        } else checks++;
      }
      await allowed(completeChore(bob, repeat, 0));
      let data = (await getDoc(chore(alice, repeat))).data();
      assert.equal(data.occurrence, 1);
      assert.equal(data.done, false);
      assert.equal(data.dueDate.toMillis(), Date.UTC(2026, 11, 5 + (repeat === 'daily' ? 1 : 7)));
      checks++;
      await denied(updateDoc(chore(alice, repeat), { occurrence: 1,
        dueDate: Timestamp.fromMillis(Date.UTC(2026, 11, 5 + (repeat === 'daily' ? 1 : 7))) }));
      await allowed(completeChore(alice, repeat, 1));
      data = (await getDoc(chore(bob, repeat))).data();
      assert.equal(data.occurrence, 2);
      assert.equal(data.dueDate.toMillis(), Date.UTC(2026, 11, 5 + (repeat === 'daily' ? 2 : 14)));
      checks++;
    }
    await denied(getDoc(feature(eve)));
    await denied(setDoc(feature(eve), { title: 'Stolen' }));
    await denied(getDoc(feature(guest)));
    await denied(setDoc(doc(guest, 'households/00000000000000000000'), details));
    await denied(getDoc(user(guest, 'alice')));
    await denied(updateDoc(home(guest), { memberUids: arrayUnion('guest') }));

    // multiple households and private selection don't affect other members
    await env.withSecurityRulesDisabled(async context => {
      await setDoc(doc(context.firestore(), `households/${second}`), legacyDetails);
    });
    await allowed(getDoc(doc(alice, `households/${second}`)));
    await allowed(updateDoc(doc(alice, `households/${second}`), { hasPet: true, petName: 'Legacy pet' }));
    await denied(updateDoc(doc(alice, `households/${second}`), { creatorUid: 'alice' }));
    assert.equal((await getDoc(doc(alice, `households/${second}`))).data().creatorUid, undefined);
    checks++;
    const singleExpense = doc(alice, `households/${second}/expenses/legacy-label`);
    await allowed(setDoc(singleExpense, { ...expenseData(), payerUid: 'alice', payerLabel: 'alice',
      participantUids: ['alice'] }));
    const legacyMember = doc(alice, `households/${second}/members/alice`);
    assert.equal((await getDoc(legacyMember)).exists(), false);
    checks++;
    await allowed(runTransaction(alice, async tx => {
      const record = await tx.get(legacyMember);
      if (!record.exists()) tx.set(legacyMember, { label: 'alice@example.com' });
    }));
    assert.deepEqual((await getDocs(collection(alice, `households/${second}/members`))).docs
      .map(record => [record.id, record.data().label]), [['alice', 'alice@example.com']]);
    checks++;
    await allowed(setDoc(user(alice, 'alice'), { activeHouseholdId: second }));
    assert.equal((await getDoc(user(bob, 'bob'))).data().activeHouseholdId, code);
    checks++;
    await allowed(updateDoc(home(alice), { memberUids: arrayRemove('alice') }));
    await denied(getDoc(home(alice)));
    await denied(getDoc(member(alice, 'alice')));
    await denied(getDocs(collection(alice, `${path}/members`)));
    await denied(setDoc(member(alice, 'alice'), { label: 'alice@example.com' }));
    await allowed(getDoc(user(alice, 'alice')));
    await allowed(getDoc(member(bob, 'alice')));
    assert.deepEqual((await getDoc(home(bob))).data().memberUids, ['bob']);
    checks++;
    await allowed(getDoc(home(bob)));
    await allowed(getDoc(feature(bob)));

    await denied(setDoc(chore(bob, 'departed-assignee'), { ...choreData(),
      assigneeUid: 'alice', assigneeLabel: 'alice@example.com' }));
    await allowed(updateDoc(chore(bob, 'one-time'), { done: true }));
    await allowed(completeChore(bob, 'daily', 2));
    assert.equal((await getDoc(chore(bob, 'alice-assigned'))).data().assigneeLabel, 'alice@example.com');
    checks++;
    await allowed(completeChore(bob, 'alice-assigned', 0));

    await denied(getDoc(expense(alice)));
    await denied(setDoc(expense(alice, 'left'), expenseData()));
    await allowed(getDoc(expense(bob, 'alice-paid')));
    const history = (await getDoc(expense(bob, 'alice-paid'))).data();
    assert.deepEqual(history.participantUids, ['alice', 'bob']);
    assert.equal(history.payerLabel, 'alice@example.com');
    checks++;
    await denied(setDoc(expense(bob, 'stale'), { ...expenseData(), creatorUid: 'bob' }));
    await denied(setDoc(expense(bob, 'departed-payer'), { ...expenseData(),
      creatorUid: 'bob', payerUid: 'alice', payerLabel: 'alice@example.com', participantUids: ['bob'] }));
    await allowed(setDoc(expense(bob, 'single'), { ...expenseData(), creatorUid: 'bob', participantUids: ['bob'] }));

    const joinAgain = writeBatch(alice);
    joinAgain.update(home(alice), { memberUids: arrayUnion('alice') });
    joinAgain.set(member(alice, 'alice'), { label: 'alice@example.com' });
    await allowed(joinAgain.commit());
    await allowed(updateDoc(home(eve), { memberUids: arrayUnion('eve') }));
    const threePersonExpense = { ...expenseData(), participantUids: ['eve', 'bob', 'alice'],
      payerUid: 'eve', payerLabel: 'eve' };
    await allowed(setDoc(expense(alice, 'three'), threePersonExpense));
    await denied(setDoc(expense(alice, 'three-missing'), expenseData()));
    assert.deepEqual((await getDoc(expense(alice, 'three'))).data().participantUids, ['eve', 'bob', 'alice']);
    assert.deepEqual((await getDoc(expense(alice, 'alice-paid'))).data().participantUids, ['alice', 'bob']);
    checks++;
    await allowed(updateDoc(home(eve), { memberUids: arrayRemove('eve') }));
    await allowed(updateDoc(home(alice), { memberUids: arrayRemove('alice') }));

    const leave = writeBatch(bob);
    leave.update(home(bob), { memberUids: arrayRemove('bob') });
    leave.set(user(bob, 'bob'), { activeHouseholdId: null });
    await allowed(leave.commit());
    await denied(getDoc(home(bob)));
    await denied(getDoc(feature(bob)));
    await denied(completeChore(bob, 'daily', 3));
    await denied(getDoc(expense(bob)));
    await denied(getDoc(member(bob, 'bob')));
    await denied(getDocs(collection(bob, `${path}/members`)));
    await denied(setDoc(member(bob, 'bob'), { label: 'bob@example.com' }));
    assert.equal((await getDoc(user(bob, 'bob'))).data().activeHouseholdId, null);
    checks++;
    await env.withSecurityRulesDisabled(async context => {
      const data = await getDoc(home(context.firestore()));
      assert.deepEqual(data.data().memberUids, []);
      assert.equal((await getDoc(feature(context.firestore()))).data().title, 'Sweep');
      assert.equal((await getDoc(member(context.firestore(), 'alice'))).data().label, 'alice@example.com');
      assert.equal((await getDoc(member(context.firestore(), 'bob'))).data().label, 'bob@example.com');
    });
    checks++;

    const profileCode = 'P'.repeat(20);
    const profileHome = db => doc(db, `households/${profileCode}`);
    const profileMember = (db, uid) => doc(db, `households/${profileCode}/members/${uid}`);
    await allowed(setDoc(user(eve, 'eve'), { displayName: 'Eve' }));
    await allowed(runTransaction(eve, async tx => {
      const profile = await tx.get(user(eve, 'eve'));
      tx.set(profileHome(eve), { ...details, memberUids: ['eve'], creatorUid: 'eve' });
      tx.set(user(eve, 'eve'), { activeHouseholdId: profileCode }, { merge: true });
      tx.set(profileMember(eve, 'eve'), { label: 'eve@example.com', displayName: profile.data().displayName });
    }));
    assert.equal((await getDoc(profileHome(eve))).data().creatorUid, 'eve');
    assert.equal((await getDoc(profileMember(eve, 'eve'))).data().displayName, 'Eve');
    checks++;
    await allowed(updateDoc(user(bob, 'bob'), { displayName: 'Bob' }));
    await allowed(runTransaction(bob, async tx => {
      const profile = await tx.get(user(bob, 'bob'));
      tx.update(profileHome(bob), { memberUids: arrayUnion('bob') });
      tx.set(user(bob, 'bob'), { activeHouseholdId: profileCode }, { merge: true });
      tx.set(profileMember(bob, 'bob'), { label: 'bob@example.com', displayName: profile.data().displayName });
    }));
    assert.equal((await getDoc(profileMember(eve, 'bob'))).data().displayName, 'Bob');
    assert.equal((await getDoc(profileMember(bob, 'eve'))).data().displayName, 'Eve');
    checks++;
    const namedChore = doc(eve, `households/${profileCode}/chores/named`);
    await allowed(setDoc(namedChore, { ...choreData(), assigneeLabel: 'Bob' }));
    await denied(setDoc(doc(eve, `households/${profileCode}/chores/email-instead-of-name`), choreData()));
    await denied(getDoc(user(eve, 'bob')));
    await denied(getDoc(user(bob, 'eve')));
    await denied(getDoc(user(guest, 'eve')));
    await denied(updateDoc(user(eve, 'bob'), { displayName: 'Stolen' }));
    await denied(setDoc(user(bob, 'eve'), { displayName: 'Stolen' }));
    await denied(updateDoc(profileMember(eve, 'bob'), { displayName: 'Stolen' }));
    await denied(setDoc(profileMember(bob, 'eve'), { label: 'eve@example.com', displayName: 'Stolen' }));
    await denied(deleteDoc(user(eve, 'eve')));
    await denied(updateDoc(profileHome(bob), { creatorUid: 'bob' }));

    for (const displayName of ['', ' ', '\t\n', ' leading', 'trailing ', '\nAlice\n', 'a'.repeat(81), null, 123]) {
      await denied(updateDoc(user(bob, 'bob'), { displayName }));
      await denied(updateDoc(profileMember(bob, 'bob'), { displayName }));
    }
    for (const displayName of ['B', 'b'.repeat(80), 'Élodie 王']) {
      await allowed(updateDoc(user(bob, 'bob'), { displayName }));
      await allowed(updateDoc(profileMember(bob, 'bob'), { displayName }));
    }
    await denied(updateDoc(user(bob, 'bob'), { displayName: 'Bob', role: 'admin' }));
    await denied(updateDoc(profileMember(bob, 'bob'), { displayName: 'Bob', role: 'admin' }));
    await denied(updateDoc(profileMember(bob, 'bob'), { label: 'Bob', displayName: 'Bob' }));

    const profileExpense = (db, id) => doc(db, `households/${profileCode}/expenses/${id}`);
    const namedExpense = () => ({ ...expenseData(), creatorUid: 'eve', participantUids: ['eve', 'bob'] });
    await allowed(setDoc(profileExpense(eve, 'before-rename'), namedExpense()));
    await allowed(runTransaction(bob, async tx => {
      const profile = await tx.get(user(bob, 'bob'));
      tx.update(doc(bob, `households/${second}`), { memberUids: arrayUnion('bob') });
      tx.set(doc(bob, `households/${second}/members/bob`),
        { label: 'bob@example.com', displayName: profile.data().displayName });
    }));
    await allowed(runTransaction(bob, async tx => {
      await tx.get(user(bob, 'bob'));
      await tx.get(profileHome(bob));
      await tx.get(doc(bob, `households/${second}`));
      tx.set(user(bob, 'bob'), { displayName: 'Robert' }, { merge: true });
      tx.set(profileMember(bob, 'bob'), { label: 'bob@example.com', displayName: 'Robert' });
      tx.set(doc(bob, `households/${second}/members/bob`), { label: 'bob@example.com', displayName: 'Robert' });
    }));
    assert.equal((await getDoc(user(bob, 'bob'))).data().activeHouseholdId, profileCode);
    assert.equal((await getDoc(profileMember(eve, 'bob'))).data().displayName, 'Robert');
    assert.equal((await getDoc(doc(alice, `households/${second}/members/bob`))).data().displayName, 'Robert');
    assert.equal((await getDoc(profileExpense(eve, 'before-rename'))).data().payerLabel, 'bob@example.com');
    checks++;
    await allowed(setDoc(profileExpense(eve, 'after-rename'), namedExpense()));
    await denied(setDoc(profileExpense(eve, 'name-is-not-email'), { ...namedExpense(), payerLabel: 'Robert' }));

    await allowed(updateDoc(profileMember(bob, 'bob'), { displayName: deleteField() }));
    await allowed(runTransaction(bob, async tx => {
      const profile = await tx.get(user(bob, 'bob'));
      tx.set(profileMember(bob, 'bob'), { label: 'bob@example.com', displayName: profile.data().displayName });
    }));
    assert.equal((await getDoc(profileMember(eve, 'bob'))).data().displayName, 'Robert');
    assert.equal((await getDoc(profileHome(eve))).data().creatorUid, 'eve');
    assert.equal((await getDoc(doc(bob, `households/${second}`))).data().creatorUid, undefined);
    checks++;
    const grocery = (db, id) => doc(db, `households/${profileCode}/groceries/${id}`);
    await allowed(setDoc(grocery(eve, 'milk'), { name: 'Milk', checked: false, createdAt: serverTimestamp() }));
    await allowed(runTransaction(bob, async tx => {
      await tx.get(profileHome(bob));
      await tx.get(grocery(bob, 'milk'));
      tx.update(grocery(bob, 'milk'), { name: 'Oat milk', checked: true });
    }));
    assert.equal((await getDoc(grocery(eve, 'milk'))).data().name, 'Oat milk');
    assert.equal((await getDoc(grocery(eve, 'milk'))).data().checked, true);
    checks++;
    await denied(getDoc(grocery(alice, 'milk')));
    await denied(updateDoc(grocery(alice, 'milk'), { name: 'Other home' }));
    await denied(deleteDoc(grocery(alice, 'milk')));
    await allowed(setDoc(grocery(eve, 'bread'), { name: 'Bread', checked: false, createdAt: serverTimestamp() }));
    await allowed(runTransaction(bob, async tx => {
      await tx.get(profileHome(bob));
      const milk = await tx.get(grocery(bob, 'milk'));
      const missing = await tx.get(grocery(bob, 'already-removed'));
      if (milk.exists()) tx.delete(milk.ref);
      if (missing.exists()) tx.delete(missing.ref);
    }));
    assert.equal((await getDoc(grocery(eve, 'milk'))).exists(), false);
    assert.equal((await getDoc(grocery(eve, 'bread'))).exists(), true);
    checks++;
    await allowed(deleteDoc(grocery(bob, 'bread')));

    const dailyPet = db => doc(db, `households/${profileCode}/petCare/daily`);
    const petHistory = db => collection(db, `households/${profileCode}/petHistory`);
    const petEvent = (db, id) => doc(petHistory(db), id);
    const petKeys = ['morning_walk', 'night_walk', 'breakfast', 'dinner', 'medication'];
    async function savePet(db, uid, id, day, key, checked) {
      return runTransaction(db, async tx => {
        const home = await tx.get(profileHome(db));
        assert.ok(home.data().memberUids.includes(uid));
        if ((await tx.get(petEvent(db, id))).exists()) return;
        const before = await tx.get(dailyPet(db));
        const data = before.data() || {};
        const sameDay = data.day === day;
        if ((sameDay && data[key] === true) === checked) return;
        const person = (await tx.get(profileMember(db, uid))).data();
        const by = person.displayName || person.label;
        const next = sameDay ? { ...data } : { day, ...Object.fromEntries(petKeys.map(key => [key, false])) };
        next[key] = checked;
        next[`${key}ActivityId`] = id;
        next.lastActivityId = id;
        if (checked) {
          next[`${key}By`] = by;
          next[`${key}At`] = serverTimestamp();
        } else {
          delete next[`${key}By`];
          delete next[`${key}At`];
        }
        tx.set(dailyPet(db), next);
        tx.set(petEvent(db, id), { key, checked, uid, by, day, at: serverTimestamp(),
          previousId: sameDay ? data[`${key}ActivityId`] || '' : '' });
      });
    }
    await env.withSecurityRulesDisabled(async context => {
      await setDoc(dailyPet(context.firestore()), { day: '2026-12-06', breakfast: true });
    });
    await allowed(getDoc(dailyPet(bob)));
    assert.equal((await getDocs(petHistory(bob))).size, 0);
    await allowed(savePet(eve, 'eve', 'walk', '2026-12-06', 'morning_walk', true));
    const walk = (await getDoc(dailyPet(bob))).data();
    const savedWalk = (await getDoc(petEvent(bob, 'walk'))).data();
    assert.equal(walk.morning_walkBy, 'Eve');
    assert.equal(walk.breakfast, true);
    assert.ok(walk.morning_walkAt instanceof Timestamp);
    assert.equal(savedWalk.uid, 'eve');
    assert.equal(savedWalk.by, 'Eve');
    assert.ok(walk.morning_walkAt.isEqual(savedWalk.at));
    checks++;
    await allowed(savePet(bob, 'bob', 'medication', '2026-12-06', 'medication', true));
    await allowed(Promise.all([
      savePet(bob, 'bob', 'medication', '2026-12-06', 'medication', true),
      savePet(bob, 'bob', 'medication', '2026-12-06', 'medication', true)
    ]));
    assert.equal((await getDocs(petHistory(eve))).size, 2);
    assert.equal((await getDoc(petEvent(eve, 'medication'))).data().by, 'Robert');
    await allowed(savePet(bob, 'bob', 'correction', '2026-12-06', 'morning_walk', false));
    const correction = (await getDoc(petEvent(eve, 'correction'))).data();
    assert.equal(correction.checked, false);
    assert.equal(correction.previousId, 'walk');
    assert.equal((await getDoc(dailyPet(eve))).data().morning_walkAt, undefined);
    await allowed(savePet(eve, 'eve', 'walk', '2026-12-06', 'morning_walk', true));
    assert.equal((await getDoc(dailyPet(eve))).data().morning_walk, false);
    assert.ok((await getDoc(petEvent(bob, 'walk'))).data().at.isEqual(savedWalk.at));
    assert.equal((await getDocs(petHistory(eve))).size, 3);
    await allowed(savePet(eve, 'eve', 'unchanged', '2026-12-06', 'medication', true));
    assert.equal((await getDocs(petHistory(eve))).size, 3);
    checks++;

    await denied(updateDoc(dailyPet(bob), { dinner: true }));
    await denied(setDoc(petEvent(bob, 'standalone'), { ...savedWalk, uid: 'bob', by: 'Robert', at: serverTimestamp() }));
    for (const invalid of [{ uid: 'eve' }, { by: 'Forged' }, { at: Timestamp.fromMillis(1) },
      { key: 'bath' }, { checked: 'yes' }, { previousId: 'wrong' }, { extra: true }]) {
      const batch = writeBatch(bob);
      batch.update(dailyPet(bob), { dinner: true, dinnerActivityId: 'invalid', lastActivityId: 'invalid' });
      batch.set(petEvent(bob, 'invalid'), { key: 'dinner', checked: true, uid: 'bob', by: 'Robert',
        day: '2026-12-06', at: serverTimestamp(), previousId: '', ...invalid });
      await denied(batch.commit());
      assert.equal((await getDoc(dailyPet(eve))).data().dinner, undefined);
      assert.equal((await getDoc(petEvent(eve, 'invalid'))).exists(), false);
      checks++;
    }
    await allowed(savePet(bob, 'bob', 'invalid', '2026-12-06', 'dinner', true));
    await allowed(savePet(bob, 'bob', 'invalid', '2026-12-06', 'dinner', true));
    assert.equal((await getDocs(petHistory(eve))).size, 4);
    assert.equal((await getDoc(dailyPet(eve))).data().dinnerActivityId, 'invalid');
    checks++;
    await denied(updateDoc(petEvent(eve, 'walk'), { by: 'Changed' }));
    await denied(deleteDoc(petEvent(bob, 'walk')));
    await denied(getDoc(dailyPet(alice)));
    await denied(setDoc(dailyPet(guest), { day: '2026-12-06', dinner: true }));
    await denied(getDocs(petHistory(alice)));
    await denied(getDoc(petEvent(guest, 'walk')));
    await denied(savePet(alice, 'alice', 'intrusion', '2026-12-06', 'dinner', true));
    await denied(setDoc(petEvent(guest, 'intrusion'), savedWalk));

    await allowed(savePet(bob, 'bob', 'next-day', '2026-12-07', 'dinner', true));
    const nextDay = (await getDoc(dailyPet(eve))).data();
    assert.equal(nextDay.breakfast, false);
    assert.equal(nextDay.breakfastBy, undefined);
    assert.equal(nextDay.dinner, true);
    assert.equal(nextDay.medication, false);
    assert.equal(nextDay.medicationAt, undefined);
    assert.ok((await getDoc(petEvent(bob, 'walk'))).data().at.isEqual(savedWalk.at));
    await allowed(savePet(eve, 'eve', 'walk', '2026-12-06', 'morning_walk', true));
    assert.equal((await getDoc(dailyPet(eve))).data().day, '2026-12-07');
    assert.equal((await getDocs(petHistory(eve))).size, 5);
    checks++;
    for (let index = 0; index < 32; index++) {
      await allowed(savePet(bob, 'bob', `recent-${index}`, '2026-12-07', 'medication', index % 2 === 0));
    }
    const recent = await getDocs(query(petHistory(eve), orderBy('at', 'desc'), limit(30)));
    assert.equal(recent.size, 30);
    assert.equal(recent.docs[0].id, 'recent-31');
    assert.ok(recent.docs.every((record, index) => index === 0 ||
      record.data().at.toMillis() <= recent.docs[index - 1].data().at.toMillis()));
    assert.equal((await getDocs(petHistory(bob))).size, 37);
    checks++;

    await env.withSecurityRulesDisabled(async context => {
      await setDoc(dailyPet(context.firestore()), {
        morning_walk: true, night_walk: true, breakfast: true, dinner: true
      });
    });
    assert.equal((await getDoc(dailyPet(bob))).data().day, undefined);
    await allowed(savePet(eve, 'eve', 'legacy-no-day', '2026-12-08', 'morning_walk', true));
    const migratedDaily = (await getDoc(dailyPet(bob))).data();
    const migratedHistory = (await getDoc(petEvent(bob, 'legacy-no-day'))).data();
    assert.ok(migratedDaily.morning_walkAt instanceof Timestamp);
    assert.deepEqual(migratedDaily, {
      day: '2026-12-08', morning_walk: true, night_walk: false,
      breakfast: false, dinner: false, medication: false,
      morning_walkActivityId: 'legacy-no-day', lastActivityId: 'legacy-no-day',
      morning_walkBy: 'Eve', morning_walkAt: migratedHistory.at
    });
    assert.deepEqual(migratedHistory, {
      key: 'morning_walk', checked: true, uid: 'eve', by: 'Eve', day: '2026-12-08',
      at: migratedDaily.morning_walkAt, previousId: ''
    });
    checks++;

    const visit = db => doc(db, `households/${profileCode}/appointments/vet`);
    await allowed(setDoc(visit(eve), { title: 'Vet', date: 'Dec. 8, 2026', time: '2:00 PM',
      dateKey: '2026-12-08', timeKey: '14:00', createdAt: serverTimestamp() }));
    assert.equal((await getDoc(visit(bob))).data().dateKey, '2026-12-08');
    checks++;
    await denied(getDoc(visit(alice)));
    await denied(setDoc(visit(guest), { title: 'Other visit' }));

    await allowed(setDoc(grocery(eve, 'rename-preserved'), {
      name: 'Bread', checked: false, createdAt: serverTimestamp()
    }));
    const beforeRename = (await getDoc(profileHome(bob))).data();
    const beforeAccount = (await getDoc(user(bob, 'bob'))).data();
    const protectedCollections = ['members', 'expenses', 'chores', 'groceries', 'petCare', 'petHistory', 'appointments'];
    async function householdRecords() {
      return Promise.all(protectedCollections.map(async name => {
        const records = await getDocs(collection(bob, `households/${profileCode}/${name}`));
        assert.ok(records.size > 0, `Expected existing ${name} records`);
        return records.docs.map(record => [record.id, record.data()]);
      }));
    }
    const beforeRecords = await householdRecords();
    await allowed(runTransaction(bob, async tx => {
      await tx.get(user(bob, 'bob'));
      tx.update(profileHome(bob), { name: '  Our renamed home  '.trim() });
    }));
    assert.deepEqual((await getDoc(profileHome(eve))).data(), { ...beforeRename, name: 'Our renamed home' });
    assert.equal((await getDoc(profileHome(eve))).id, profileCode);
    assert.deepEqual((await getDoc(user(bob, 'bob'))).data(), beforeAccount);
    assert.deepEqual(await householdRecords(), beforeRecords);
    checks++;
    for (const name of ['A', 'a'.repeat(80), 'Élodie 王']) {
      await allowed(updateDoc(profileHome(eve), { name }));
      assert.equal((await getDoc(profileHome(bob))).data().name, name);
      checks++;
    }
    const renamed = (await getDoc(profileHome(bob))).data();
    for (const name of ['', ' ', '\n\t', 'a'.repeat(81), null, 123, deleteField()]) {
      await denied(updateDoc(profileHome(bob), { name }));
    }
    for (const change of [
      { creatorUid: 'bob' }, { creatorUid: deleteField() },
      { memberUids: arrayRemove('bob') }, { memberUids: arrayUnion('alice') },
      { hasPet: !renamed.hasPet }, { petName: 'Changed pet' },
      { inviteCode: 'different' }, { hasPet: deleteField() }
    ]) {
      await denied(updateDoc(profileHome(bob), { name: 'Protected rename', ...change }));
    }
    await denied(updateDoc(profileHome(alice), { name: 'Outsider rename' }));
    await denied(updateDoc(profileHome(guest), { name: 'Guest rename' }));
    await denied(updateDoc(profileHome(alice), { name: 'Join and rename', memberUids: arrayUnion('alice') }));
    assert.deepEqual((await getDoc(profileHome(bob))).data(), renamed);
    assert.deepEqual(await householdRecords(), beforeRecords);
    checks++;

    const legacyHome = doc(alice, `households/${second}`);
    const legacyBeforeRename = (await getDoc(legacyHome)).data();
    await allowed(updateDoc(legacyHome, { name: 'Renamed legacy home' }));
    assert.deepEqual((await getDoc(legacyHome)).data(), { ...legacyBeforeRename, name: 'Renamed legacy home' });
    assert.equal((await getDoc(legacyHome)).data().creatorUid, undefined);
    await denied(updateDoc(legacyHome, { name: 'Assign creator', creatorUid: 'alice' }));
    checks++;

    console.log(`Passed ${checks} Firestore emulator checks.`);
  } finally {
    await env.cleanup();
  }
}

main().catch(error => { console.error(error); process.exitCode = 1; });
