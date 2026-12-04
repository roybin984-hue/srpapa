const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_sr_123";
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

function buildValidConfig(uid, ts) {
  return {
    userId: uid,
    operatorName: "SR",
    nodeName: "SR-NODE-01",
    onlineConnected: true,
    hostRunning: true,
    vaultLocked: false,
    maintenanceMode: false,
    maintenanceMessage: "System under scheduled maintenance by SR",
    activeFileId: "payload_1",
    hostPort: 8090,
    autoInstalled: true,
    credits: 1,
    createdAt: ts,
    updatedAt: ts,
  };
}

function buildValidHostedFile(uid, ts) {
  return {
    userId: uid,
    fileName: "config_bundle.json",
    mimeType: "application/json",
    sizeBytes: 128,
    sha256Hash: "a".repeat(64),
    encryptedPayload: "ZW5jcnlwdGVkX3BheWxvYWRfZGF0YQ==",
    encryptionIv: "MTIzNDU2Nzg5MDEy",
    active: true,
    createdAt: ts,
    updatedAt: ts,
  };
}

test("Unauthenticated users are denied across config, hostedFiles, logs, and coupons", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const ts = new Date(Date.now() - 1000);
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("config").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("hostedFiles").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("logs").get());
  await assertFails(unauthDb.collection("coupons").doc("SR-GAMER-123456").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("config").doc("main").set(buildValidConfig(ALICE_UID, ts))
  );
});

test("Owner can create and partially update HostConfig including credits, while extra/immutable/future fields fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const configRef = aliceDb.collection("users").doc(ALICE_UID).collection("config").doc("main");

  await assertSucceeds(configRef.set(buildValidConfig(ALICE_UID, created)));

  await assertSucceeds(
    configRef.update({
      vaultLocked: true,
      hostRunning: false,
      maintenanceMode: true,
      credits: 5,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject negative credits
  await assertFails(
    configRef.update({
      credits: -1,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject immutable createdAt mutation
  await assertFails(
    configRef.update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject ghost field ("id")
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("config").doc("ghost").set({
      ...buildValidConfig(ALICE_UID, created),
      id: "ghost",
    })
  );
});

test("Owner can create, update, list, and delete HostedFile; invalid sizes/hashes fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const filesCol = aliceDb.collection("users").doc(ALICE_UID).collection("hostedFiles");

  await assertSucceeds(filesCol.doc("file_1").set(buildValidHostedFile(ALICE_UID, created)));
  await assertSucceeds(filesCol.get());

  await assertSucceeds(
    filesCol.doc("file_1").update({
      active: false,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  await assertFails(
    filesCol.doc("file_bad").set({
      ...buildValidHostedFile(ALICE_UID, created),
      sha256Hash: "short",
    })
  );

  // Support 5 MB+ (e.g. 6 MB) chunked hosted files cleanly, reject >10 MB
  await assertSucceeds(
    filesCol.doc("file_6mb").set({
      ...buildValidHostedFile(ALICE_UID, created),
      sizeBytes: 6 * 1024 * 1024,
      encryptedPayload: "CHUNKED",
    })
  );
  await assertSucceeds(
    filesCol.doc("file_6mb").collection("chunks").doc("chunk_0000").set({
      userId: ALICE_UID,
      fileId: "file_6mb",
      chunkIndex: 0,
      data: "ZW5jcnlwdGVkX2NodW5r",
    })
  );
  await assertFails(
    filesCol.doc("file_too_big").set({
      ...buildValidHostedFile(ALICE_UID, created),
      sizeBytes: 11 * 1024 * 1024,
    })
  );

  await assertSucceeds(filesCol.doc("file_1").delete());
});

test("Owner can append and list TerminalLogEntry, updates are denied", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ts = new Date(Date.now() - 2000);
  const logsCol = aliceDb.collection("users").doc(ALICE_UID).collection("logs");

  await assertSucceeds(
    logsCol.doc("log_1").set({
      userId: ALICE_UID,
      level: "SUCCESS",
      source: "PKG",
      message: "Auto-installed Python 3.8-3.13 and core modules for SR",
      createdAt: ts,
    })
  );

  await assertSucceeds(logsCol.get());
  await assertFails(logsCol.doc("log_1").update({ message: "tampered" }));
});

test("Coupons enforce creator, credit bounds, single redemption per user, and maxUses limit", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const ts = new Date(Date.now() - 2000);
  const code = "SR-GAMER-AB12CD";

  await assertSucceeds(
    aliceDb.collection("coupons").doc(code).set({
      code,
      createdBy: ALICE_UID,
      creditsReward: 5,
      maxUses: 1,
      usedCount: 0,
      createdAt: ts,
    })
  );

  // Bob cannot delete Alice's coupon
  await assertFails(bobDb.collection("coupons").doc(code).delete());

  // Bob cannot tamper creditsReward
  await assertFails(
    bobDb.collection("coupons").doc(code).update({
      creditsReward: 999,
      usedCount: 1,
    })
  );

  // Bob redeems once (batch: increment usedCount + write redemption marker)
  const bobBatch = bobDb.batch();
  bobBatch.update(bobDb.collection("coupons").doc(code), { usedCount: 1 });
  bobBatch.set(bobDb.collection("coupons").doc(code).collection("redemptions").doc(BOB_UID), {
    userId: BOB_UID,
    code,
    redeemedAt: ts,
  });
  await assertSucceeds(bobBatch.commit());

  // Second redemption exceeds maxUses=1 and fails
  await assertFails(aliceDb.collection("coupons").doc(code).update({ usedCount: 2 }));

  // Creator Alice can delete coupon
  await assertSucceeds(aliceDb.collection("coupons").doc(code).delete());
});

test("Cross-user isolation: Alice cannot read or write Bob's documents", async () => {
  const ts = new Date(Date.now() - 10000);
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const bobBase = context.firestore().collection("users").doc(BOB_UID);
    await bobBase.collection("config").doc("main").set(buildValidConfig(BOB_UID, ts));
    await bobBase.collection("hostedFiles").doc("secret_1").set(buildValidHostedFile(BOB_UID, ts));
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("config").doc("main").get());
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("hostedFiles").get());
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("config").doc("main").update({
      vaultLocked: false,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Shared admin ZIP/script payloads allow signed-in reads while preventing tampering by non-uploaders", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const ts = new Date(Date.now() - 2000);

  await assertFails(unauthDb.collection("sharedPayloads").get());

  await assertSucceeds(
    aliceDb.collection("sharedPayloads").doc("shared_zip_1").set({
      uploadedBy: ALICE_UID,
      fileName: "bot_pack.zip",
      mimeType: "application/zip",
      sizeBytes: 6 * 1024 * 1024,
      sha256Hash: "b".repeat(64),
      encryptedPayload: "CHUNKED",
      encryptionIv: "MTIzNDU2Nzg5MDEy",
      active: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertSucceeds(
    aliceDb.collection("sharedPayloads").doc("shared_zip_1").collection("chunks").doc("chunk_0000").set({
      uploadedBy: ALICE_UID,
      fileId: "shared_zip_1",
      chunkIndex: 0,
      data: "ZW5jcnlwdGVkX3ppcF9jaHVuaw==",
    })
  );

  // Any signed-in user (Bob) can safely read the encrypted shared ZIP payload
  await assertSucceeds(bobDb.collection("sharedPayloads").get());
  await assertSucceeds(bobDb.collection("sharedPayloads").doc("shared_zip_1").collection("chunks").get());

  // Non-uploader Bob cannot overwrite or delete Alice's shared ZIP payload
  await assertFails(
    bobDb.collection("sharedPayloads").doc("shared_zip_1").update({
      active: false,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(bobDb.collection("sharedPayloads").doc("shared_zip_1").delete());

  // Uploader Alice can delete it
  await assertSucceeds(aliceDb.collection("sharedPayloads").doc("shared_zip_1").delete());
});

test("AccessKeys enforce SR-GAMER- prefix, duration>=1m, 100-device limits, scoped list, reset, revocation & creator controls", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext("charlie_789").firestore();
  const ts = new Date(Date.now() - 2000);
  const keyCode = "SR-GAMER-TEST99";

  // HostConfig supports telegramChannelUrl and telegramPromptEnabled
  const cfgRef = aliceDb.collection("users").doc(ALICE_UID).collection("config").doc("main");
  await assertSucceeds(cfgRef.set({
    ...buildValidConfig(ALICE_UID, ts),
    telegramChannelUrl: "https://t.me/srtermhost",
    telegramPromptEnabled: true,
  }));

  await assertFails(unauthDb.collection("accessKeys").doc(keyCode).get());

  // Keys without SR-GAMER- prefix or short suffixes are strictly rejected
  for (const badCode of ["SR-KEY-TEST99", "BAD-123456", "GAMER-123456", "SR-GAMER-12"]) {
    await assertFails(aliceDb.collection("accessKeys").doc(badCode).get());
    await assertFails(
      aliceDb.collection("accessKeys").doc(badCode).set({
        code: badCode,
        createdBy: ALICE_UID,
        label: "Bad Prefix",
        durationMinutes: 10,
        maxDevices: 1,
        boundDevices: [],
        activatedAtMillis: 0,
        expiresAtMillis: 0,
        revoked: false,
        createdAt: ts,
        updatedAt: ts,
      })
    );
  }

  // Cannot create 0-minute key
  await assertFails(
    aliceDb.collection("accessKeys").doc(keyCode).set({
      code: keyCode,
      createdBy: ALICE_UID,
      label: "Bad",
      durationMinutes: 0,
      maxDevices: 1,
      boundDevices: [],
      activatedAtMillis: 0,
      expiresAtMillis: 0,
      revoked: false,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Valid 1-device, 10-minute SR-GAMER- key
  await assertSucceeds(
    aliceDb.collection("accessKeys").doc(keyCode).set({
      code: keyCode,
      createdBy: ALICE_UID,
      label: "User Pass",
      durationMinutes: 10,
      maxDevices: 1,
      boundDevices: [],
      activatedAtMillis: 0,
      expiresAtMillis: 0,
      revoked: false,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Scoped list query succeeds for creator, while unfiltered scan or Bob querying Alice's keys fails
  await assertSucceeds(aliceDb.collection("accessKeys").where("createdBy", "==", ALICE_UID).get());
  await assertFails(bobDb.collection("accessKeys").get());
  await assertFails(bobDb.collection("accessKeys").where("createdBy", "==", ALICE_UID).get());

  const actMs = Date.now() - 1000;
  const expMs = actMs + 600000;
  // Bob binds first device safely
  await assertSucceeds(
    bobDb.collection("accessKeys").doc(keyCode).update({
      boundDevices: ["dev_1"],
      activatedAtMillis: actMs,
      expiresAtMillis: expMs,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Exceeding 1 device limit fails
  await assertFails(
    charlieDb.collection("accessKeys").doc(keyCode).update({
      boundDevices: ["dev_1", "dev_2"],
      activatedAtMillis: actMs,
      expiresAtMillis: expMs,
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // User cannot extend expiresAtMillis
  await assertFails(
    bobDb.collection("accessKeys").doc(keyCode).update({
      boundDevices: ["dev_1"],
      activatedAtMillis: actMs,
      expiresAtMillis: expMs + 9999999,
      updatedAt: new Date(Date.now() - 300),
    })
  );

  // Non-creator Bob cannot revoke or delete
  await assertFails(
    bobDb.collection("accessKeys").doc(keyCode).update({
      revoked: true,
      updatedAt: new Date(Date.now() - 200),
    })
  );
  await assertFails(bobDb.collection("accessKeys").doc(keyCode).delete());

  // Creator Alice resets boundDevices without revoking, allowing Charlie to bind fresh slot
  await assertSucceeds(
    aliceDb.collection("accessKeys").doc(keyCode).update({
      boundDevices: [],
      updatedAt: new Date(Date.now() - 150),
    })
  );
  await assertSucceeds(
    charlieDb.collection("accessKeys").doc(keyCode).update({
      boundDevices: ["dev_charlie"],
      activatedAtMillis: actMs,
      expiresAtMillis: expMs,
      updatedAt: new Date(Date.now() - 120),
    })
  );

  // 100-device SR-GAMER- key creation & multi-device binding
  const key100 = "SR-GAMER-100DEVS";
  await assertSucceeds(
    aliceDb.collection("accessKeys").doc(key100).set({
      code: key100,
      createdBy: ALICE_UID,
      label: "100 Phones",
      durationMinutes: 60,
      maxDevices: 100,
      boundDevices: [],
      activatedAtMillis: 0,
      expiresAtMillis: 0,
      revoked: false,
      createdAt: ts,
      updatedAt: ts,
    })
  );
  await assertSucceeds(
    bobDb.collection("accessKeys").doc(key100).update({
      boundDevices: ["phone_01", "phone_02"],
      activatedAtMillis: actMs,
      expiresAtMillis: expMs,
      updatedAt: new Date(Date.now() - 100),
    })
  );

  // Creator Alice can revoke and delete
  await assertSucceeds(
    aliceDb.collection("accessKeys").doc(keyCode).update({
      boundDevices: [],
      revoked: true,
      updatedAt: new Date(Date.now() - 90),
    })
  );
  await assertSucceeds(aliceDb.collection("accessKeys").doc(keyCode).delete());
  await assertSucceeds(aliceDb.collection("accessKeys").doc(key100).delete());
});

