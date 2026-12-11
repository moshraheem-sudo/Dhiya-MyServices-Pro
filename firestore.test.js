const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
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

test("Unauthenticated access is denied across all user subcollections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("companies").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("subscribers").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("transactions").get());
});

test("Authenticated owner can create and update user account, companies, packages, and subscribers", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 2000);

  // UserAccount
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Mohammed",
      email: "mo@example.com",
      planType: "TRIAL",
      trialDaysLeft: 14,
      subscriptionStatus: "ACTIVE",
      extraSeats: 2,
      aiDailyCount: 0,
      aiLastResetDay: "2026-12-10",
      aiConsentAccepted: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Company
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("companies").doc("comp_1").set({
      userId: ALICE_UID,
      name: "Al-Noor Fiber ISP",
      providerType: "SAS4",
      subscriptionStatus: "ACTIVE",
      agentCode: "NOOR-7721",
      portalEnabled: true,
      whatsappConnected: true,
      cashboxOpeningBalance: 500000,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Package
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("packages").doc("pkg_1").set({
      userId: ALICE_UID,
      companyId: "comp_1",
      name: "Fiber 50Mbps",
      providerType: "SAS4",
      speedMbps: 50,
      durationDays: 30,
      purchaseCost: 15000,
      sellingPrice: 30000,
      subManagerPrice: 22000,
      portalVisible: true,
      sortOrder: 1,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Subscriber
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("subscribers").doc("sub_1").set({
      userId: ALICE_UID,
      companyId: "comp_1",
      fullName: "Ali Hassan",
      username: "ali_fiber",
      phone: "07701234567",
      packageId: "pkg_1",
      packageName: "Fiber 50Mbps",
      status: "ACTIVE",
      online: true,
      withoutInternet: false,
      neglected: false,
      telegramLinked: false,
      debtAmount: 0,
      creditBalance: 0,
      fixedPrice: 0,
      discountAmount: 0,
      packagePrice: 30000,
      remainingDays: 20,
      expiryDateMillis: Date.now() + 20 * 86400000,
      downloadGb: 120.5,
      uploadGb: 35.2,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Partial update on subscriber
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("subscribers").doc("sub_1").update({
      debtAmount: 15000,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject ghost field on subscriber
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("subscribers").doc("sub_1").update({
      ghostField: "bad",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject immutable createdAt overwrite
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("subscribers").doc("sub_1").update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Authenticated owner can write finance, inventory, sales, team, devices, portal, and notifications", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("inventoryItems").doc("inv_1").set({
      userId: ALICE_UID,
      companyId: "comp_1",
      name: "MikroTik hAP ac2",
      sku: "MT-HAP-AC2",
      unit: "قطعة",
      sellingPrice: 85000,
      unitCost: 65000,
      averageCost: 65000,
      quantity: 10,
      damagedQuantity: 0,
      faultyQuantity: 0,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("sales").doc("sale_1").set({
      userId: ALICE_UID,
      companyId: "comp_1",
      customerType: "WALK_IN",
      customerName: "زبون عابر",
      paymentType: "CASH",
      totalAmount: 85000,
      paidAmount: 85000,
      totalCost: 65000,
      profitAmount: 20000,
      itemsSummary: "MikroTik hAP ac2 x1",
      cancelled: false,
      soldAtMillis: Date.now(),
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("recurringExpenses").doc("rec_1").set({
      userId: ALICE_UID,
      companyId: "comp_1",
      title: "إيجار البرج الرئيسي",
      category: "RENT",
      amount: 250000,
      frequency: "MONTHLY",
      autoAdd: false,
      paused: false,
      nextDueMillis: Date.now() + 86400000,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("settlements").doc("set_1").set({
      userId: ALICE_UID,
      companyId: "comp_1",
      openingBalance: 100000,
      carriedBalance: 50000,
      expectedAmount: 450000,
      actualReceived: 450000,
      differenceAmount: 0,
      actorName: "المدير العام",
      cancelled: false,
      settledAtMillis: Date.now(),
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("teamMembers").doc("tm_1").set({
      userId: ALICE_UID,
      companyId: "comp_1",
      name: "أحمد الفني",
      role: "EMPLOYEE",
      phone: "07801112233",
      active: true,
      balance: 0,
      debt: 50000,
      points: 10,
      cashLimit: 500000,
      debtLimit: 200000,
      restrictionsEnabled: true,
      canManageSubscribers: true,
      canRenew: true,
      canCollectDebt: true,
      canDeleteSubscriber: false,
      canViewReports: false,
      canSettleCashbox: false,
      salaryAmount: 600000,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("portalSettings").doc("comp_1").set({
      userId: ALICE_UID,
      companyId: "comp_1",
      showSubscriptionStatus: true,
      showConnectionInfo: true,
      showUsageStats: true,
      showFinancialLedger: true,
      showDeviceWifiInfo: true,
      allowQrLogin: true,
      qrExpiryHours: 24,
      autoScheduleEnabled: true,
      reminderDaysBefore: 3,
      reminderHour: 10,
      dndEnabled: false,
      createdAt: now,
      updatedAt: now,
    })
  );
});

test("Cross-user isolation blocks Bob from reading or writing Alice's workspace", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 2000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("companies").doc("comp_1").set({
      userId: ALICE_UID,
      name: "Alice ISP",
      providerType: "LOCAL",
      subscriptionStatus: "ACTIVE",
      agentCode: "ALC-1001",
      portalEnabled: true,
      whatsappConnected: false,
      cashboxOpeningBalance: 0,
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("companies").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("companies").doc("comp_1").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("companies").doc("comp_1").update({
      name: "Hijacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Future timestamp injection and @DocumentId id field injection are rejected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const future = new Date(Date.now() + 120000);
  const now = new Date(Date.now() - 2000);

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("companies").doc("comp_bad").set({
      userId: ALICE_UID,
      name: "Future ISP",
      providerType: "LOCAL",
      subscriptionStatus: "ACTIVE",
      agentCode: "FUT-1001",
      portalEnabled: true,
      whatsappConnected: false,
      cashboxOpeningBalance: 0,
      createdAt: future,
      updatedAt: future,
    })
  );

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("companies").doc("comp_id_bad").set({
      id: "comp_id_bad",
      userId: ALICE_UID,
      name: "ID Leak ISP",
      providerType: "LOCAL",
      subscriptionStatus: "ACTIVE",
      agentCode: "IDL-1001",
      portalEnabled: true,
      whatsappConnected: false,
      cashboxOpeningBalance: 0,
      createdAt: now,
      updatedAt: now,
    })
  );
});
