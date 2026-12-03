const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");
const {
  initializeTestEnvironment,
  assertSucceeds,
  assertFails,
} = require("@firebase/rules-unit-testing");

const PROJECT_ID = "gen-lang-client-0066829062";
const DATABASE_ID = "ai-studio-android-amarhisa-49fa6844-e1d0-4f66-a917-6042d5964bc7";
const ALICE = "user_alice_123";
const BOB = "user_bob_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

let testEnv;

before(async () => {
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      host: emulatorHost,
      port: emulatorPort,
      rules: fs.readFileSync("./firestore.rules", "utf8"),
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

function dbFor(uid) {
  const ctx = uid ? testEnv.authenticatedContext(uid) : testEnv.unauthenticatedContext();
  return ctx.firestore(DATABASE_ID);
}

function nowDate() {
  return new Date(Date.now() - 1000);
}

function validProfile(uid, ts = nowDate()) {
  return {
    userId: uid,
    displayName: "MD Shariful Islam",
    userCountryCode: "BD",
    mainCurrencyCode: "BDT",
    secondaryCurrencyCode: "KWD",
    monthlyBudget: 45000,
    createdAt: ts,
    updatedAt: ts,
  };
}

function validAccount(uid, ts = nowDate()) {
  return {
    userId: uid,
    localId: 1,
    name: "Trust Bank Salary",
    type: "DEBIT_BANK",
    balance: 52000.5,
    creditLimit: 0,
    bankOrProvider: "Trust Bank",
    accountSubtype: "Savings",
    cardNetwork: "Visa",
    accountNumberLast4: "4321",
    colorArgb: 4278355143,
    currencyCode: "BDT",
    localCreatedAtMillis: 1763800000000,
    createdAt: ts,
    updatedAt: ts,
  };
}

function validTransaction(uid, includeTransferTo = false, ts = nowDate()) {
  const payload = {
    userId: uid,
    localId: 101,
    title: "Weekly Bazaar",
    amount: 1500.0,
    type: includeTransferTo ? "TRANSFER" : "EXPENSE",
    category: includeTransferTo ? "TRANSFER" : "GROCERIES",
    subcategory: "Market",
    accountLocalId: 1,
    note: "Parsed via Voice Entry",
    currencyCode: "BDT",
    timestampMillis: 1763800001000,
    createdAt: ts,
    updatedAt: ts,
  };
  if (includeTransferTo) {
    payload.toAccountLocalId = 2;
  }
  return payload;
}

function validGoal(uid, ts = nowDate()) {
  return {
    userId: uid,
    localId: 10,
    name: "Emergency Fund",
    targetAmount: 100000,
    savedAmount: 25000,
    dueDateMillis: 1795000000000,
    colorArgb: 4279286657,
    localCreatedAtMillis: 1763800000000,
    createdAt: ts,
    updatedAt: ts,
  };
}

function validLoan(uid, ts = nowDate()) {
  return {
    userId: uid,
    localId: 20,
    personName: "Rahim",
    loanType: "OWED_TO_ME",
    totalAmount: 10000,
    paidAmount: 2000,
    note: "Short-term loan",
    dueDateMillis: 1795000000000,
    currencyCode: "BDT",
    localCreatedAtMillis: 1763800000000,
    createdAt: ts,
    updatedAt: ts,
  };
}

function validBudget(uid, ts = nowDate()) {
  return {
    userId: uid,
    categoryName: "GROCERIES",
    limitAmount: 15000,
    createdAt: ts,
    updatedAt: ts,
  };
}

test("denies all unauthenticated reads and writes across all collections", async () => {
  const anonDb = dbFor(null);
  await assertFails(anonDb.collection("users").doc(ALICE).get());
  await assertFails(anonDb.collection("users").doc(ALICE).set(validProfile(ALICE)));
  await assertFails(anonDb.collection("users").doc(ALICE).collection("accounts").get());
  await assertFails(anonDb.collection("users").doc(ALICE).collection("accounts").doc("acc_1").set(validAccount(ALICE)));
  await assertFails(anonDb.collection("users").doc(ALICE).collection("transactions").get());
  await assertFails(anonDb.collection("users").doc(ALICE).collection("transactions").doc("tx_101").set(validTransaction(ALICE)));
  await assertFails(anonDb.collection("users").doc(ALICE).collection("goals").get());
  await assertFails(anonDb.collection("users").doc(ALICE).collection("loans").get());
  await assertFails(anonDb.collection("users").doc(ALICE).collection("budgets").get());
});

test("enforces strict cross-user isolation (Bob cannot read, list, create, update, or delete Alice's records)", async () => {
  const aliceDb = dbFor(ALICE);
  const bobDb = dbFor(BOB);

  await assertSucceeds(aliceDb.collection("users").doc(ALICE).set(validProfile(ALICE)));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE).collection("accounts").doc("acc_1").set(validAccount(ALICE)));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE).collection("transactions").doc("tx_101").set(validTransaction(ALICE)));

  await assertFails(bobDb.collection("users").doc(ALICE).get());
  await assertFails(bobDb.collection("users").get());
  await assertFails(bobDb.collection("users").doc(ALICE).collection("accounts").get());
  await assertFails(bobDb.collection("users").doc(ALICE).collection("accounts").doc("acc_1").get());
  await assertFails(bobDb.collection("users").doc(ALICE).collection("accounts").doc("acc_2").set(validAccount(BOB)));
  await assertFails(bobDb.collection("users").doc(ALICE).collection("accounts").doc("acc_1").update({ balance: 0, updatedAt: nowDate() }));
  await assertFails(bobDb.collection("users").doc(ALICE).collection("accounts").doc("acc_1").delete());
  await assertFails(bobDb.collection("users").doc(ALICE).collection("transactions").get());
});

test("allows owner CRUD & partial updates across profile, accounts (including INVESTMENT), transactions, goals, loans, and budgets", async () => {
  const aliceDb = dbFor(ALICE);

  // Profile
  const profileRef = aliceDb.collection("users").doc(ALICE);
  await assertSucceeds(profileRef.set(validProfile(ALICE)));
  await assertSucceeds(profileRef.get());
  await assertSucceeds(profileRef.update({ displayName: "Shariful Updated", updatedAt: nowDate() }));

  // Accounts / Cards (including Business Investment & Capital)
  const accRef = aliceDb.collection("users").doc(ALICE).collection("accounts").doc("acc_1");
  await assertSucceeds(accRef.set(validAccount(ALICE)));
  const invAccRef = aliceDb.collection("users").doc(ALICE).collection("accounts").doc("acc_2");
  await assertSucceeds(invAccRef.set({
    ...validAccount(ALICE),
    localId: 2,
    name: "Rahman E-Commerce",
    type: "INVESTMENT",
    balance: 250000,
    bankOrProvider: "E-Commerce / Online Shop",
    accountSubtype: "Partner 50%",
    cardNetwork: "",
    accountNumberLast4: "",
  }));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE).collection("accounts").get());
  await assertSucceeds(accRef.update({ balance: 48500.5, updatedAt: nowDate() }));
  await assertSucceeds(invAccRef.update({ balance: 300000, updatedAt: nowDate() }));
  await assertSucceeds(invAccRef.delete());

  // Transactions (expense without optional toAccountLocalId + transfer with toAccountLocalId)
  const txRef = aliceDb.collection("users").doc(ALICE).collection("transactions").doc("tx_101");
  await assertSucceeds(txRef.set(validTransaction(ALICE, false)));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE).collection("transactions").doc("tx_102").set(validTransaction(ALICE, true)));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE).collection("transactions").get());
  await assertSucceeds(txRef.update({ amount: 1650.0, updatedAt: nowDate() }));
  await assertSucceeds(txRef.delete());

  // Goals
  const goalRef = aliceDb.collection("users").doc(ALICE).collection("goals").doc("goal_10");
  await assertSucceeds(goalRef.set(validGoal(ALICE)));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE).collection("goals").get());
  await assertSucceeds(goalRef.update({ savedAmount: 35000, updatedAt: nowDate() }));
  await assertSucceeds(goalRef.delete());

  // Loans
  const loanRef = aliceDb.collection("users").doc(ALICE).collection("loans").doc("loan_20");
  await assertSucceeds(loanRef.set(validLoan(ALICE)));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE).collection("loans").get());
  await assertSucceeds(loanRef.update({ paidAmount: 5000, updatedAt: nowDate() }));
  await assertSucceeds(loanRef.delete());

  // Budgets
  const budgetRef = aliceDb.collection("users").doc(ALICE).collection("budgets").doc("budget_GROCERIES");
  await assertSucceeds(budgetRef.set(validBudget(ALICE)));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE).collection("budgets").get());
  await assertSucceeds(budgetRef.update({ limitAmount: 18000, updatedAt: nowDate() }));
  await assertSucceeds(budgetRef.delete());

  await assertSucceeds(accRef.delete());
});

test("rejects shadow-field injection, immutable createdAt/userId mutation, future timestamps, and invalid amounts", async () => {
  const aliceDb = dbFor(ALICE);
  const accRef = aliceDb.collection("users").doc(ALICE).collection("accounts").doc("acc_1");

  // Shadow field injection (including unexpected "id" or "isAdmin")
  await assertFails(accRef.set({ ...validAccount(ALICE), isAdmin: true }));
  await assertFails(accRef.set({ ...validAccount(ALICE), id: "acc_1" }));

  // Oversized string
  await assertFails(accRef.set({ ...validAccount(ALICE), name: "X".repeat(121) }));

  // Future timestamp spoofing
  const futureTs = new Date(Date.now() + 3600_000);
  await assertFails(accRef.set({ ...validAccount(ALICE), createdAt: futureTs }));

  // Invalid zero/negative transaction amount
  await assertFails(aliceDb.collection("users").doc(ALICE).collection("transactions").doc("tx_bad").set({
    ...validTransaction(ALICE),
    amount: 0,
  }));

  // Valid create, then immutable createdAt / userId update rejection
  await assertSucceeds(accRef.set(validAccount(ALICE)));
  await assertFails(accRef.update({ createdAt: new Date(1700000000000), updatedAt: nowDate() }));
  await assertFails(accRef.update({ userId: BOB, updatedAt: nowDate() }));
});
