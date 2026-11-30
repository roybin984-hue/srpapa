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

test("Unauthenticated users are denied across config, hostedFiles, and logs", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const ts = new Date(Date.now() - 1000);
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("config").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("hostedFiles").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("logs").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("config").doc("main").set(buildValidConfig(ALICE_UID, ts))
  );
});

test("Owner can create and partially update HostConfig, while extra/immutable/future fields fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const configRef = aliceDb.collection("users").doc(ALICE_UID).collection("config").doc("main");

  await assertSucceeds(configRef.set(buildValidConfig(ALICE_UID, created)));

  // Partial update toggling vaultLocked and maintenanceMode
  await assertSucceeds(
    configRef.update({
      vaultLocked: true,
      hostRunning: false,
      maintenanceMode: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject immutable createdAt mutation
  await assertFails(
    configRef.update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject ghost field ("id" or "isAdmin") on create
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("config").doc("ghost").set({
      ...buildValidConfig(ALICE_UID, created),
      id: "ghost",
    })
  );

  // Reject invalid port bounds
  await assertFails(
    configRef.update({
      hostPort: 80,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject future timestamp
  await assertFails(
    configRef.update({
      vaultLocked: false,
      updatedAt: new Date(Date.now() + 60000),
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

  // Invalid sha256Hash length
  await assertFails(
    filesCol.doc("file_bad").set({
      ...buildValidHostedFile(ALICE_UID, created),
      sha256Hash: "short",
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
      message: "Auto-installed openssl-aes256 and http-daemon for SR",
      createdAt: ts,
    })
  );

  await assertSucceeds(logsCol.get());

  // Logs are immutable
  await assertFails(logsCol.doc("log_1").update({ message: "tampered" }));

  // Invalid level rejected
  await assertFails(
    logsCol.doc("log_2").set({
      userId: ALICE_UID,
      level: "DEBUG",
      source: "PKG",
      message: "Invalid level",
      createdAt: ts,
    })
  );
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
