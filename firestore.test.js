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
const CHARLIE_UID = "charlie_789";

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

test("Unauthenticated users cannot read or write any collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("players").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("clubs").where("memberUids", "array-contains", ALICE_UID).get());
  await assertFails(unauthDb.collection("convocatorias").where("memberUids", "array-contains", ALICE_UID).get());
});

test("Players collection enforces owner-only access and schema validation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 1000);

  await assertSucceeds(
    aliceDb.collection("players").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      preferredPositions: ["MED", "DEL"],
      notificationsEnabled: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Cross-user read & write denied
  await assertFails(bobDb.collection("players").doc(ALICE_UID).get());
  await assertFails(
    bobDb.collection("players").doc(ALICE_UID).update({
      displayName: "Hacked",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Invalid position rejected
  await assertFails(
    bobDb.collection("players").doc(BOB_UID).set({
      userId: BOB_UID,
      displayName: "Bob",
      preferredPositions: ["INVALID"],
      notificationsEnabled: true,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Partial update preserving createdAt succeeds
  await assertSucceeds(
    aliceDb.collection("players").doc(ALICE_UID).update({
      displayName: "Alice Pro",
      preferredPositions: ["POR"],
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Clubs, Convocatorias, and Attendees support multi-friend workflow and deny non-members", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 5000);

  // Alice creates a club
  await assertSucceeds(
    aliceDb.collection("clubs").doc("LUNES-2026").set({
      name: "Pena de los Pachangas",
      ownerId: ALICE_UID,
      inviteCode: "LUNES-2026",
      memberUids: [ALICE_UID],
      createdAt: now,
      updatedAt: now,
    })
  );

  // Unfiltered list fails
  await assertFails(aliceDb.collection("clubs").get());
  // Filtered member query succeeds
  await assertSucceeds(aliceDb.collection("clubs").where("memberUids", "array-contains", ALICE_UID).get());

  // Bob joins club using invite code
  await assertSucceeds(
    bobDb.collection("clubs").doc("LUNES-2026").update({
      memberUids: [ALICE_UID, BOB_UID],
      updatedAt: new Date(Date.now() - 3000),
    })
  );

  // Alice creates a convocatoria
  await assertSucceeds(
    aliceDb.collection("convocatorias").doc("conv_1").set({
      clubId: "LUNES-2026",
      ownerId: ALICE_UID,
      memberUids: [ALICE_UID, BOB_UID],
      title: "Pachangas 20:00",
      location: "Campo Norte",
      matchDateEpochMs: Date.now() + 86400000,
      minPlayers: 14,
      status: "OPEN",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Charlie (non-member) cannot read or confirm attendance
  await assertFails(charlieDb.collection("convocatorias").doc("conv_1").get());
  await assertFails(
    charlieDb.collection("convocatorias").doc("conv_1").collection("attendees").doc(CHARLIE_UID).set({
      convocatoriaId: "conv_1",
      clubId: "LUNES-2026",
      userId: CHARLIE_UID,
      addedByUid: CHARLIE_UID,
      memberUids: [ALICE_UID, BOB_UID, CHARLIE_UID],
      displayName: "Charlie",
      preferredPositions: ["DEF"],
      guest: false,
      attendanceStatus: "CONFIRMED",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Bob confirms attendance and adds a manual substitute without app
  await assertSucceeds(
    bobDb.collection("convocatorias").doc("conv_1").collection("attendees").doc(BOB_UID).set({
      convocatoriaId: "conv_1",
      clubId: "LUNES-2026",
      userId: BOB_UID,
      addedByUid: BOB_UID,
      memberUids: [ALICE_UID, BOB_UID],
      displayName: "Bob",
      preferredPositions: ["DEF", "MED"],
      guest: false,
      attendanceStatus: "CONFIRMED",
      createdAt: now,
      updatedAt: now,
    })
  );

  await assertSucceeds(
    bobDb.collection("convocatorias").doc("conv_1").collection("attendees").doc("guest_1").set({
      convocatoriaId: "conv_1",
      clubId: "LUNES-2026",
      userId: "",
      addedByUid: BOB_UID,
      memberUids: [ALICE_UID, BOB_UID],
      displayName: "Suplente Javi",
      preferredPositions: ["POR"],
      guest: true,
      attendanceStatus: "CONFIRMED",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Filtered attendee list succeeds
  await assertSucceeds(
    aliceDb.collection("convocatorias").doc("conv_1").collection("attendees")
      .where("memberUids", "array-contains", ALICE_UID).get()
  );
});
