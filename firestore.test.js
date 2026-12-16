const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ADMIN_UID = "admin_001";
const EMP_UID = "emp_001";
const OTHER_UID = "stranger_999";
const PAIRING_KEY = "a1b2c3d4e5f60718293a4b5c6d7e8f901234567890abcdef1234567890abcdef";
const LAN_SECRET = "0123456789abcdef0123456789abcdef";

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
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

async function seedWorkspaceAndActiveEmployee() {
  const now = new Date(Date.now() - 2000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("workspaces").doc(ADMIN_UID).set({
      adminUid: ADMIN_UID,
      adminEmail: "admin@gudang.id",
      workspaceName: "Gudang Utama",
      pinHash: "f".repeat(64),
      pinSalt: "1234567890abcdef",
      pairingKey: PAIRING_KEY,
      lanSecret: LAN_SECRET,
      pinVersion: 1,
      createdAt: now,
      updatedAt: now,
    });
    await db.collection("pairingCodes").doc(PAIRING_KEY).set({
      adminUid: ADMIN_UID,
      workspaceName: "Gudang Utama",
      lanSecret: LAN_SECRET,
      pinVersion: 1,
      createdAt: now,
      updatedAt: now,
    });
    await db.collection("workspaces").doc(ADMIN_UID).collection("config").doc("catalog").set({
      adminUid: ADMIN_UID,
      commodities: [{ id: "cengkeh", name: "Cengkeh", sackThresholdKg: 80.0, autoSackTareKg: 1.0, sortOrder: 0 }],
      updatedAt: now,
    });
    await db.collection("workspaces").doc(ADMIN_UID).collection("devices").doc(EMP_UID).set({
      adminUid: ADMIN_UID,
      employeeUid: EMP_UID,
      employeeEmail: "karyawan@gudang.id",
      deviceLabel: "HP Timbang 1",
      pairingKey: PAIRING_KEY,
      status: "active",
      pinVersion: 1,
      pairedAt: now,
      updatedAt: now,
    });
  });
}

test("Unauthenticated users are denied everywhere", async () => {
  await seedWorkspaceAndActiveEmployee();
  const unauth = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauth.collection("workspaces").doc(ADMIN_UID).get());
  await assertFails(unauth.collection("pairingCodes").doc(PAIRING_KEY).get());
  await assertFails(unauth.collection("workspaces").doc(ADMIN_UID).collection("pendingTickets").get());
});

test("Pairing codes cannot be listed, only fetched by exact hash; valid employee can pair", async () => {
  await seedWorkspaceAndActiveEmployee();
  const now = new Date(Date.now() - 1000);
  const strangerDb = testEnv.authenticatedContext(OTHER_UID).firestore();

  // Cannot list pairingCodes
  await assertFails(strangerDb.collection("pairingCodes").get());

  // Knowing exact pairingKey allows single get & device creation
  await assertSucceeds(strangerDb.collection("pairingCodes").doc(PAIRING_KEY).get());
  await assertSucceeds(
    strangerDb.collection("workspaces").doc(ADMIN_UID).collection("devices").doc(OTHER_UID).set({
      adminUid: ADMIN_UID,
      employeeUid: OTHER_UID,
      employeeEmail: "emp2@gudang.id",
      deviceLabel: "HP Timbang 2",
      pairingKey: PAIRING_KEY,
      status: "active",
      pinVersion: 1,
      pairedAt: now,
      updatedAt: now,
    })
  );

  // Wrong pairingKey fails device creation
  await assertFails(
    strangerDb.collection("workspaces").doc(ADMIN_UID).collection("devices").doc(OTHER_UID).set({
      adminUid: ADMIN_UID,
      employeeUid: OTHER_UID,
      employeeEmail: "emp2@gudang.id",
      deviceLabel: "HP Palsu",
      pairingKey: "0".repeat(64),
      status: "active",
      pinVersion: 1,
      pairedAt: now,
      updatedAt: now,
    })
  );
});

test("Catalog is readable by Admin & active Employee, writable only by Admin, blocked for Stranger/Revoked", async () => {
  await seedWorkspaceAndActiveEmployee();
  const now = new Date(Date.now() - 1000);
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const empDb = testEnv.authenticatedContext(EMP_UID).firestore();
  const strangerDb = testEnv.authenticatedContext(OTHER_UID).firestore();

  await assertSucceeds(adminDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("catalog").get());
  await assertSucceeds(empDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("catalog").get());
  await assertFails(strangerDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("catalog").get());

  // Employee cannot modify catalog
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("catalog").update({
      commodities: [],
      updatedAt: now,
    })
  );

  // Admin can update sackThresholdKg in catalog
  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("catalog").update({
      commodities: [{ id: "cengkeh", name: "Cengkeh", sackThresholdKg: 75.0, autoSackTareKg: 1.2, sortOrder: 0 }],
      updatedAt: now,
    })
  );

  // Admin revokes employee -> employee immediately loses catalog read
  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("devices").doc(EMP_UID).update({
      status: "revoked",
      updatedAt: now,
    })
  );
  await assertFails(empDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("catalog").get());
});

test("Pending tickets lifecycle: employee create/edit/query own; admin list/approve/delete; stranger denied", async () => {
  await seedWorkspaceAndActiveEmployee();
  const created = new Date(Date.now() - 2000);
  const updated = new Date(Date.now() - 1000);
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const empDb = testEnv.authenticatedContext(EMP_UID).firestore();
  const strangerDb = testEnv.authenticatedContext(OTHER_UID).firestore();

  const pendingPayload = {
    adminUid: ADMIN_UID,
    employeeUid: EMP_UID,
    employeeName: "HP Timbang 1",
    depositorName: "Pak Budi",
    commodityId: "cengkeh",
    commodityName: "Cengkeh",
    sackThresholdKg: 80.0,
    autoSackTareKg: 1.0,
    mode: "NOTA_30",
    weights: [50.5, 82.0],
    totalBrutoKg: 132.5,
    totalSacks: 3,
    status: "PENDING",
    createdAt: created,
    updatedAt: created,
  };

  await assertSucceeds(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("pendingTickets").doc("t1").set(pendingPayload)
  );

  // Shadow field injection rejected
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("pendingTickets").doc("t2").set({
      ...pendingPayload,
      id: "t2",
    })
  );

  // Employee filtered query succeeds; unfiltered query fails
  await assertSucceeds(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("pendingTickets").where("employeeUid", "==", EMP_UID).get()
  );
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("pendingTickets").get()
  );

  // Employee can update their own pending ticket
  await assertSucceeds(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("pendingTickets").doc("t1").update({
      depositorName: "Pak Budi Baru",
      updatedAt: updated,
    })
  );

  // Stranger cannot read or delete
  await assertFails(strangerDb.collection("workspaces").doc(ADMIN_UID).collection("pendingTickets").doc("t1").get());

  // Admin can list all pending tickets and delete on approve
  await assertSucceeds(adminDb.collection("workspaces").doc(ADMIN_UID).collection("pendingTickets").get());
  await assertSucceeds(adminDb.collection("workspaces").doc(ADMIN_UID).collection("pendingTickets").doc("t1").delete());
});

test("Approved tickets are strictly Admin-only (zero Employee read/write)", async () => {
  await seedWorkspaceAndActiveEmployee();
  const now = new Date(Date.now() - 1000);
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const empDb = testEnv.authenticatedContext(EMP_UID).firestore();

  const approvedPayload = {
    adminUid: ADMIN_UID,
    depositorName: "Pak Budi",
    commodityId: "cengkeh",
    commodityName: "Cengkeh",
    sackThresholdKg: 80.0,
    mode: "NOTA_30",
    weights: [50.5, 82.0],
    totalBrutoKg: 132.5,
    totalSacks: 3,
    sackTareKg: 3.0,
    moistureDeductionKg: 1.5,
    impurityDeductionKg: 0.0,
    nettoKg: 128.0,
    adminNote: "Kering baik",
    weigherName: "HP Timbang 1",
    approvedAt: now,
    updatedAt: now,
  };

  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("approvedTickets").doc("app_1").set(approvedPayload)
  );
  await assertSucceeds(adminDb.collection("workspaces").doc(ADMIN_UID).collection("approvedTickets").get());
  await assertFails(empDb.collection("workspaces").doc(ADMIN_UID).collection("approvedTickets").get());
  await assertFails(empDb.collection("workspaces").doc(ADMIN_UID).collection("approvedTickets").doc("app_1").get());
});

test("Alerts: Admin sends unread alert, target Employee acknowledges once to read", async () => {
  await seedWorkspaceAndActiveEmployee();
  const sent = new Date(Date.now() - 2000);
  const ack = new Date(Date.now() - 1000);
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const empDb = testEnv.authenticatedContext(EMP_UID).firestore();

  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("alerts").doc("al_1").set({
      adminUid: ADMIN_UID,
      targetEmployeeUid: EMP_UID,
      targetDeviceLabel: "HP Timbang 1",
      message: "Cek ulang timbangan!",
      senderName: "Admin Gudang",
      deliveryChannel: "LAN",
      status: "unread",
      sentAt: sent,
    })
  );

  // Employee queries only their own alerts
  await assertSucceeds(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("alerts").where("targetEmployeeUid", "==", EMP_UID).get()
  );

  // Employee acknowledges alert
  await assertSucceeds(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("alerts").doc("al_1").update({
      status: "read",
      acknowledgedAt: ack,
    })
  );

  // Terminal state lock: Employee cannot re-mutate status back to unread once read
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("alerts").doc("al_1").update({
      status: "unread",
      acknowledgedAt: ack,
    })
  );
});

test("Forwarded Order Invoice Alert: Admin sends checklist + image, Employee acks once & updates checklist quietly", async () => {
  await seedWorkspaceAndActiveEmployee();
  const sent = new Date(Date.now() - 2000);
  const ack = new Date(Date.now() - 1000);
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const empDb = testEnv.authenticatedContext(EMP_UID).firestore();

  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("alerts").doc("ord_1").set({
      adminUid: ADMIN_UID,
      targetEmployeeUid: EMP_UID,
      targetDeviceLabel: "HP Timbang 1",
      message: "Siapkan order Koperasi Merah Putih",
      senderName: "Admin Gudang",
      deliveryChannel: "FIRESTORE",
      status: "unread",
      sentAt: sent,
      alertType: "ORDER_INVOICE",
      invoiceNumber: "INV3766595",
      recipientName: "Koperasi Merah Putih - Maninili Induk",
      checklistItems: [
        { id: "i1", name: "Hollow Plafon 3x3x0.3", quantity: "60.00 btg", checked: false },
        { id: "i2", name: "Paku Beton 2\"", quantity: "2.00 dz", checked: false },
      ],
      imageBase64: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
    })
  );

  // Employee acknowledges to read
  await assertSucceeds(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("alerts").doc("ord_1").update({
      status: "read",
      acknowledgedAt: ack,
    })
  );

  // After reading, employee can toggle checklist items quietly without altering status or admin content
  await assertSucceeds(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("alerts").doc("ord_1").update({
      checklistItems: [
        { id: "i1", name: "Hollow Plafon 3x3x0.3", quantity: "60.00 btg", checked: true },
        { id: "i2", name: "Paku Beton 2\"", quantity: "2.00 dz", checked: false },
      ],
    })
  );

  // Employee cannot overwrite invoiceNumber or message after reading
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("alerts").doc("ord_1").update({
      message: "Diubah karyawan",
    })
  );
});

test("Stock Book: Admin owns stockMeta/stockPrivate/stockPublic; Employee is read-only on allowed categories and never sees stockPrivate", async () => {
  await seedWorkspaceAndActiveEmployee();
  const now = new Date(Date.now() - 1000);
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const empDb = testEnv.authenticatedContext(EMP_UID).firestore();
  const strangerDb = testEnv.authenticatedContext(OTHER_UID).firestore();

  // Admin writes stockMeta allowing ATAP_PLAFON & PARALON_PIPA (revoking HASIL_BUMI)
  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("stockMeta").set({
      adminUid: ADMIN_UID,
      allowedCategories: ["ATAP_PLAFON", "PARALON_PIPA"],
      totalItems: 2,
      lastStockUpdatedAt: now,
      updatedAt: now,
    })
  );

  // Admin writes confidential stockPrivate (with ratePerUnit) & employee-safe stockPublic (without ratePerUnit)
  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("stockPrivate").doc("HASIL_BUMI").set({
      adminUid: ADMIN_UID,
      categoryId: "HASIL_BUMI",
      items: [{ id: "s1", name: "Cengkeh Kering", categoryId: "HASIL_BUMI", stockStatus: "POSITIVE", units: 120.5, uom: "Kg", ratePerUnit: 95000, defaultSalePrice: 110000 }],
      updatedAt: now,
    })
  );
  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("stockPublic").doc("HASIL_BUMI").set({
      adminUid: ADMIN_UID,
      categoryId: "HASIL_BUMI",
      items: [{ id: "s1", name: "Cengkeh Kering", categoryId: "HASIL_BUMI", stockStatus: "POSITIVE", units: 120.5, uom: "Kg", defaultSalePrice: 110000 }],
      updatedAt: now,
    })
  );
  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("stockPublic").doc("ATAP_PLAFON").set({
      adminUid: ADMIN_UID,
      categoryId: "ATAP_PLAFON",
      items: [{ id: "s2", name: "Seng Gelombang", categoryId: "ATAP_PLAFON", stockStatus: "UNKNOWN", uom: "Lbr", defaultSalePrice: 65000 }],
      updatedAt: now,
    })
  );

  // Employee can read stockMeta and allowed ATAP_PLAFON public bucket
  await assertSucceeds(empDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("stockMeta").get());
  await assertSucceeds(empDb.collection("workspaces").doc(ADMIN_UID).collection("stockPublic").doc("ATAP_PLAFON").get());

  // Employee CANNOT read revoked HASIL_BUMI category or list stockPublic blindly
  await assertFails(empDb.collection("workspaces").doc(ADMIN_UID).collection("stockPublic").doc("HASIL_BUMI").get());
  await assertFails(empDb.collection("workspaces").doc(ADMIN_UID).collection("stockPublic").get());

  // Employee NEVER can read or list stockPrivate (confidential purchase cost)
  await assertFails(empDb.collection("workspaces").doc(ADMIN_UID).collection("stockPrivate").doc("HASIL_BUMI").get());
  await assertFails(empDb.collection("workspaces").doc(ADMIN_UID).collection("stockPrivate").get());

  // Employee is strictly read-only (cannot edit stockMeta or stockPublic)
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("stockMeta").update({
      allowedCategories: ["HASIL_BUMI", "ATAP_PLAFON"],
      updatedAt: now,
    })
  );
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("stockPublic").doc("ATAP_PLAFON").update({
      items: [],
      updatedAt: now,
    })
  );

  // Stranger denied everywhere
  await assertFails(strangerDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("stockMeta").get());
  await assertFails(strangerDb.collection("workspaces").doc(ADMIN_UID).collection("stockPublic").doc("ATAP_PLAFON").get());

  // Admin can revoke ATAP_PLAFON -> Employee immediately loses read access
  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("stockMeta").update({
      allowedCategories: ["PARALON_PIPA"],
      updatedAt: now,
    })
  );
  await assertFails(empDb.collection("workspaces").doc(ADMIN_UID).collection("stockPublic").doc("ATAP_PLAFON").get());
});

test("StockOverrides (Admin-only), AppUpdate push config, and Employee live app version reporting", async () => {
  await seedWorkspaceAndActiveEmployee();
  const now = new Date(Date.now() - 1000);
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const empDb = testEnv.authenticatedContext(EMP_UID).firestore();
  const strangerDb = testEnv.authenticatedContext(OTHER_UID).firestore();

  // 1. Admin writes config/stockOverrides; Employee & Stranger CANNOT read or write it
  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("stockOverrides").set({
      adminUid: ADMIN_UID,
      overridesByItemKey: { "paku payung|dos": "ATAP_PLAFON" },
      overridesByName: { "paku payung": "ATAP_PLAFON" },
      updatedAt: now,
    })
  );
  await assertFails(empDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("stockOverrides").get());
  await assertFails(strangerDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("stockOverrides").get());

  // 2. Admin pushes config/appUpdate with testing track URL; Employee can read it, cannot modify it
  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("appUpdate").set({
      adminUid: ADMIN_UID,
      targetVersionCode: 4,
      targetVersionName: "4.0",
      testingTrack: "INTERNAL_TESTING",
      playStoreUrl: "https://play.google.com/apps/testing/com.aistudio.timbanggudang.rkmvqp",
      releaseNotes: "Update v4.0 Buku Stok Pintar",
      pushId: "push_001",
      pushedAt: now,
      updatedAt: now,
    })
  );
  await assertSucceeds(empDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("appUpdate").get());
  await assertFails(strangerDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("appUpdate").get());
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("appUpdate").update({
      targetVersionCode: 99,
      updatedAt: now,
    })
  );

  // 3. Active Employee reports installed appVersionCode & appVersionName on own device doc
  await assertSucceeds(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("devices").doc(EMP_UID).update({
      appVersionCode: 3,
      appVersionName: "3.0",
      updatedAt: now,
    })
  );
  // Revoked employee loses access to appUpdate
  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("devices").doc(EMP_UID).update({
      status: "revoked",
      updatedAt: now,
    })
  );
  await assertFails(empDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("appUpdate").get());
});

test("AuditPhotos: active employee and admin can upload, rebind, list scoped, and delete; strangers and invalid payloads denied", async () => {
  await seedWorkspaceAndActiveEmployee();
  const now = new Date(Date.now() - 2000);
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const empDb = testEnv.authenticatedContext(EMP_UID).firestore();
  const strangerDb = testEnv.authenticatedContext(OTHER_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();

  const validEmpPhoto = {
    adminUid: ADMIN_UID,
    employeeUid: EMP_UID,
    ticketId: "ticket_pending_01",
    rowIndex: 0,
    rowId: "NOTA_30_r0",
    weightKg: 64.5,
    captureSource: "BLE_CYCLE",
    webpBase64: "UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEADsD+JaQAA3AAAAAA",
    fileSizeBytes: 32500,
    capturedAt: now,
    updatedAt: now,
  };

  // Unauthenticated & stranger denied
  await assertFails(
    unauthDb.collection("workspaces").doc(ADMIN_UID).collection("auditPhotos").doc("photo_01").set(validEmpPhoto)
  );
  await assertFails(
    strangerDb.collection("workspaces").doc(ADMIN_UID).collection("auditPhotos").doc("photo_01").set({
      ...validEmpPhoto,
      employeeUid: OTHER_UID,
    })
  );

  // Active employee creates own audit photo
  await assertSucceeds(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("auditPhotos").doc("photo_01").set(validEmpPhoto)
  );

  // Invalid captureSource denied
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("auditPhotos").doc("photo_bad_src").set({
      ...validEmpPhoto,
      captureSource: "INVALID_SRC",
    })
  );

  // Oversized base64 payload denied
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("auditPhotos").doc("photo_big").set({
      ...validEmpPhoto,
      webpBase64: "A".repeat(260001),
    })
  );

  // Employee cannot impersonate another employeeUid
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("auditPhotos").doc("photo_spoof").set({
      ...validEmpPhoto,
      employeeUid: ADMIN_UID,
    })
  );

  // Employee can rebind ticketId (partial update) and query own photos
  await assertSucceeds(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("auditPhotos").doc("photo_01").update({
      ticketId: "ticket_pending_02",
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertSucceeds(
    empDb
      .collection("workspaces")
      .doc(ADMIN_UID)
      .collection("auditPhotos")
      .where("employeeUid", "==", EMP_UID)
      .where("ticketId", "==", "ticket_pending_02")
      .get()
  );
  // Employee unfiltered list denied
  await assertFails(empDb.collection("workspaces").doc(ADMIN_UID).collection("auditPhotos").get());

  // Admin can read, query by ticketId, rebind to approved ticket, and delete
  await assertSucceeds(
    adminDb
      .collection("workspaces")
      .doc(ADMIN_UID)
      .collection("auditPhotos")
      .where("ticketId", "==", "ticket_pending_02")
      .get()
  );
  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("auditPhotos").doc("photo_01").update({
      ticketId: "approved_ticket_01",
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Admin can also create own OCR_CYCLE photo
  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("auditPhotos").doc("photo_admin_01").set({
      ...validEmpPhoto,
      employeeUid: ADMIN_UID,
      captureSource: "OCR_CYCLE",
    })
  );

  // Employee cannot read or delete Admin's photo
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("auditPhotos").doc("photo_admin_01").get()
  );
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("auditPhotos").doc("photo_admin_01").delete()
  );

  // Employee can delete own photo (overwrite / row delete) and Admin can delete any photo
  await assertSucceeds(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("auditPhotos").doc("photo_01").delete()
  );
  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("auditPhotos").doc("photo_admin_01").delete()
  );
});

test("OcrProfile: Admin and active Employee can read/update shared OCR profile; strangers, revoked, and invalid payloads denied", async () => {
  await seedWorkspaceAndActiveEmployee();
  const REVOKED_UID = "revoked_emp_001";
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const now = new Date(Date.now() - 2000);
    await db.collection("workspaces").doc(ADMIN_UID).collection("devices").doc(REVOKED_UID).set({
      adminUid: ADMIN_UID,
      employeeUid: REVOKED_UID,
      employeeEmail: "revoked@gudang.id",
      deviceLabel: "HP Dicabut",
      pairingKey: PAIRING_KEY,
      status: "revoked",
      pinVersion: 1,
      pairedAt: now,
      updatedAt: now,
    });
  });

  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const empDb = testEnv.authenticatedContext(EMP_UID).firestore();
  const strangerDb = testEnv.authenticatedContext(OTHER_UID).firestore();
  const revokedDb = testEnv.authenticatedContext(REVOKED_UID).firestore();

  const validProfile = {
    adminUid: ADMIN_UID,
    updatedByUid: ADMIN_UID,
    dominantDecimalPlaces: 2,
    dominantStepIncrement: 0.05,
    totalLearnedSamples: 24,
    commodityPriorsJson: '{"padi":{"minKg":48.0,"maxKg":58.5,"medianKg":52.65,"p10Kg":50.0,"p90Kg":55.0,"sampleCount":24}}',
    tokenCorrectionsJson: '{"526S":{"weightKg":52.65,"count":2,"updatedAtMillis":1700000000000}}',
    charConfusionsJson: '{"S->5":2,"O->0":1}',
    decimalVotesJson: '{"d2":24,"s0.05":24}',
    updatedAt: new Date(Date.now() - 1000),
  };

  // Admin can create shared OCR profile
  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("ocrProfile").doc("shared").set(validProfile)
  );

  // Active employee can read and update shared OCR profile with own updatedByUid
  await assertSucceeds(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("ocrProfile").doc("shared").get()
  );
  await assertSucceeds(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("ocrProfile").doc("shared").set({
      ...validProfile,
      updatedByUid: EMP_UID,
      totalLearnedSamples: 25,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Employee cannot spoof updatedByUid or adminUid
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("ocrProfile").doc("shared").set({
      ...validProfile,
      updatedByUid: ADMIN_UID,
      updatedAt: new Date(Date.now() - 400),
    })
  );

  // Oversized tokenCorrectionsJson or invalid decimalPlaces denied
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("ocrProfile").doc("shared").set({
      ...validProfile,
      updatedByUid: EMP_UID,
      dominantDecimalPlaces: 5,
    })
  );
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("ocrProfile").doc("shared").set({
      ...validProfile,
      updatedByUid: EMP_UID,
      tokenCorrectionsJson: "x".repeat(40001),
    })
  );

  // Stranger and revoked employee cannot read or write
  await assertFails(
    strangerDb.collection("workspaces").doc(ADMIN_UID).collection("ocrProfile").doc("shared").get()
  );
  await assertFails(
    revokedDb.collection("workspaces").doc(ADMIN_UID).collection("ocrProfile").doc("shared").get()
  );
  await assertFails(
    strangerDb.collection("workspaces").doc(ADMIN_UID).collection("ocrProfile").doc("shared").set({
      ...validProfile,
      updatedByUid: OTHER_UID,
    })
  );

  // Listing collection is denied
  await assertFails(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("ocrProfile").get()
  );

  // Employee cannot delete, Admin can delete
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("ocrProfile").doc("shared").delete()
  );
  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("ocrProfile").doc("shared").delete()
  );
});

test("CameraPolicy: Admin controls employee camera permission and global OCR toggle; active Employee read-only; Stranger denied", async () => {
  await seedWorkspaceAndActiveEmployee();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const empDb = testEnv.authenticatedContext(EMP_UID).firestore();
  const strangerDb = testEnv.authenticatedContext(OTHER_UID).firestore();

  const policy = {
    adminUid: ADMIN_UID,
    allowEmployeeCameraControl: false,
    globalOcrContributeEnabled: true,
    updatedAt: new Date(Date.now() - 1000),
  };

  // Employee cannot create cameraPolicy
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("cameraPolicy").set(policy)
  );

  // Admin can create and update cameraPolicy
  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("cameraPolicy").set(policy)
  );
  await assertSucceeds(
    adminDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("cameraPolicy").set({
      ...policy,
      allowEmployeeCameraControl: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Active employee can read policy, cannot mutate or delete
  await assertSucceeds(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("cameraPolicy").get()
  );
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("cameraPolicy").update({
      allowEmployeeCameraControl: false,
      updatedAt: new Date(Date.now() - 200),
    })
  );
  await assertFails(
    empDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("cameraPolicy").delete()
  );

  // Stranger cannot read
  await assertFails(
    strangerDb.collection("workspaces").doc(ADMIN_UID).collection("config").doc("cameraPolicy").get()
  );
});

test("GlobalOcrShards & GlobalOcrExemplars: all signed-in users can read globally; writes strictly owner-scoped and schema-validated; unauth denied", async () => {
  await seedWorkspaceAndActiveEmployee();
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();
  const empDb = testEnv.authenticatedContext(EMP_UID).firestore();
  const otherDb = testEnv.authenticatedContext(OTHER_UID).firestore();
  const now = new Date(Date.now() - 1000);

  const validShard = {
    contributorUid: EMP_UID,
    dominantDecimalPlaces: 2,
    dominantStepIncrement: 0.05,
    totalLearnedSamples: 12,
    commodityPriorsJson: '{"padi":{"minKg":50.0,"maxKg":55.0,"medianKg":52.65,"p10Kg":51.0,"p90Kg":54.0,"sampleCount":12}}',
    tokenCorrectionsJson: '{"526S":{"weightKg":52.65,"count":3,"updatedAtMillis":1700000000000}}',
    charConfusionsJson: '{"S->5":3}',
    decimalVotesJson: '{"d2":12,"s0.05":12}',
    updatedAt: now,
  };

  // Unauthenticated reads/writes denied
  await assertFails(unauthDb.collection("globalOcrShards").get());
  await assertFails(unauthDb.collection("globalOcrExemplars").get());

  // Employee writes own shard; Admin & other workspace users can read it
  await assertSucceeds(empDb.collection("globalOcrShards").doc(EMP_UID).set(validShard));
  await assertSucceeds(otherDb.collection("globalOcrShards").get());
  await assertSucceeds(adminDb.collection("globalOcrShards").doc(EMP_UID).get());

  // Other user cannot overwrite or delete Employee's shard (anti-poisoning)
  await assertFails(
    otherDb.collection("globalOcrShards").doc(EMP_UID).set({ ...validShard, contributorUid: OTHER_UID })
  );
  await assertFails(otherDb.collection("globalOcrShards").doc(EMP_UID).delete());

  // Extra PII field rejected
  await assertFails(
    empDb.collection("globalOcrShards").doc(EMP_UID).set({ ...validShard, depositorName: "Pak Budi" })
  );

  // Visual LCD Exemplar: Employee creates own exemplar; all signed-in users can read
  const validExemplar = {
    exemplarId: "ex_emp_01",
    contributorUid: EMP_UID,
    weightKg: 52.65,
    formattedWeight: "52.65",
    rawOcrText: "52.6S",
    commodityName: "Padi",
    visualHashHex: "0123456789abcdef0123456789abcdef",
    lcdCropWebpBase64: "UklGRhIAAABXRUJQVlA4TAYAAAAvAAAAAAfQ//73v/+BiOh/AAA=",
    captureSource: "MANUAL",
    createdAt: now,
    updatedAt: now,
  };

  await assertSucceeds(empDb.collection("globalOcrExemplars").doc("ex_emp_01").set(validExemplar));
  await assertSucceeds(otherDb.collection("globalOcrExemplars").get());
  await assertSucceeds(adminDb.collection("globalOcrExemplars").doc("ex_emp_01").get());

  // Other user cannot tamper with or delete Employee's exemplar
  await assertFails(
    otherDb.collection("globalOcrExemplars").doc("ex_emp_01").set({ ...validExemplar, weightKg: 999.0 })
  );
  await assertFails(otherDb.collection("globalOcrExemplars").doc("ex_emp_01").delete());

  // Invalid hash length or oversized crop rejected
  await assertFails(
    empDb.collection("globalOcrExemplars").doc("ex_emp_bad").set({
      ...validExemplar,
      exemplarId: "ex_emp_bad",
      visualHashHex: "short",
    })
  );
  await assertFails(
    empDb.collection("globalOcrExemplars").doc("ex_emp_big").set({
      ...validExemplar,
      exemplarId: "ex_emp_big",
      lcdCropWebpBase64: "A".repeat(16001),
    })
  );
});






