import { readFileSync } from "node:fs";
import { describe, it, before, after, beforeEach } from "node:test";
import {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds
} from "@firebase/rules-unit-testing";
import {
  doc,
  getDoc,
  getDocs,
  setDoc,
  updateDoc,
  deleteDoc,
  collection,
  serverTimestamp,
  Timestamp
} from "firebase/firestore";

const PROJECT_ID = "gen-lang-client-0268846618";
const DATABASE_ID = "ai-studio-android-flippdfl-5a416a2b-73c5-4711-a589-290aee685aa9";
const RULES_PATH = "firestore.rules";

let testEnv;

before(async () => {
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      databaseId: DATABASE_ID,
      rules: readFileSync(RULES_PATH, "utf8"),
      host: "127.0.0.1",
      port: 8085
    }
  });
});

beforeEach(async () => {
  await testEnv.clearFirestore();
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

describe("PeroFlip Firestore Rules", () => {
  it("denies unauthenticated access to user profile, progress, and preferences", async () => {
    const anonDb = testEnv.unauthenticatedContext().firestore(DATABASE_ID);
    await assertFails(getDoc(doc(anonDb, "users", "alice")));
    await assertFails(
      setDoc(doc(anonDb, "users", "alice"), {
        userId: "alice",
        displayName: "Alice",
        createdAt: serverTimestamp(),
        updatedAt: serverTimestamp()
      })
    );
    await assertFails(getDocs(collection(anonDb, "users", "alice", "bookProgress")));
    await assertFails(getDoc(doc(anonDb, "users", "alice", "preferences", "reader")));
  });

  it("denies cross-user reads and writes", async () => {
    await testEnv.withSecurityRulesDisabled(async (ctx) => {
      const db = ctx.firestore(DATABASE_ID);
      await setDoc(doc(db, "users", "alice"), {
        userId: "alice",
        displayName: "Alice",
        email: "alice@example.com",
        createdAt: Timestamp.fromMillis(1700000000000),
        updatedAt: Timestamp.fromMillis(1700000000000)
      });
    });

    const bobDb = testEnv.authenticatedContext("bob").firestore(DATABASE_ID);
    await assertFails(getDoc(doc(bobDb, "users", "alice")));
    await assertFails(getDocs(collection(bobDb, "users", "alice", "bookProgress")));
    await assertFails(
      setDoc(doc(bobDb, "users", "alice", "preferences", "reader"), {
        userId: "alice",
        dimLightLevel: 0,
        eyeCareLevel: 0,
        readingType: "BOOK",
        themeMode: "DARK",
        soundEnabled: true,
        readerLandscape: false,
        createdAt: serverTimestamp(),
        updatedAt: serverTimestamp()
      })
    );
  });

  it("allows owner to create and update UserProfile, rejecting immutable field edits and extra id", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore(DATABASE_ID);
    const ref = doc(aliceDb, "users", "alice");

    await assertSucceeds(
      setDoc(ref, {
        userId: "alice",
        displayName: "Alice Reader",
        email: "alice@example.com",
        createdAt: serverTimestamp(),
        updatedAt: serverTimestamp()
      })
    );

    await assertSucceeds(
      updateDoc(ref, {
        displayName: "Alice Updated",
        updatedAt: serverTimestamp()
      })
    );

    // Reject immutable createdAt modification
    await assertFails(
      updateDoc(ref, {
        createdAt: Timestamp.fromMillis(1600000000000),
        updatedAt: serverTimestamp()
      })
    );

    // Reject extra @DocumentId field 'id'
    await assertFails(
      setDoc(doc(aliceDb, "users", "alice2"), {
        id: "alice2",
        userId: "alice2",
        createdAt: serverTimestamp(),
        updatedAt: serverTimestamp()
      })
    );
  });

  it("validates BookProgress create, list, partial update, future timestamp rejection, and delete", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore(DATABASE_ID);
    const progressRef = doc(aliceDb, "users", "alice", "bookProgress", "b_abc123def456");

    await assertSucceeds(
      setDoc(progressRef, {
        userId: "alice",
        title: "Konosuba Volume 1",
        fileName: "book_sample.pdf",
        pageCount: 231,
        lastPage: 38,
        lastReadAt: 1735700000000,
        bookmarkPage: 12,
        bookmarkX: 0.4,
        bookmarkY: 0.7,
        createdAt: serverTimestamp(),
        updatedAt: serverTimestamp()
      })
    );

    await assertSucceeds(getDocs(collection(aliceDb, "users", "alice", "bookProgress")));

    await assertSucceeds(
      updateDoc(progressRef, {
        lastPage: 39,
        bookmarkPage: null,
        updatedAt: serverTimestamp()
      })
    );

    // Reject future timestamp
    await assertFails(
      setDoc(doc(aliceDb, "users", "alice", "bookProgress", "b_future"), {
        userId: "alice",
        title: "Future Book",
        fileName: "future.pdf",
        pageCount: 100,
        lastPage: 1,
        lastReadAt: 1735700000000,
        bookmarkX: 0.5,
        bookmarkY: 0.5,
        createdAt: serverTimestamp(),
        updatedAt: Timestamp.fromMillis(Date.now() + 86400000)
      })
    );

    // Reject invalid userId spoofing
    await assertFails(
      updateDoc(progressRef, {
        userId: "bob",
        updatedAt: serverTimestamp()
      })
    );

    await assertSucceeds(deleteDoc(progressRef));
  });

  it("validates ReaderPreferences enums and bounds", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore(DATABASE_ID);
    const prefRef = doc(aliceDb, "users", "alice", "preferences", "reader");

    await assertSucceeds(
      setDoc(prefRef, {
        userId: "alice",
        dimLightLevel: -2,
        eyeCareLevel: 4,
        readingType: "BOOK",
        themeMode: "DARK",
        soundEnabled: true,
        readerLandscape: false,
        createdAt: serverTimestamp(),
        updatedAt: serverTimestamp()
      })
    );

    await assertFails(
      updateDoc(prefRef, {
        themeMode: "BLUE",
        updatedAt: serverTimestamp()
      })
    );

    await assertFails(
      updateDoc(prefRef, {
        dimLightLevel: 99,
        updatedAt: serverTimestamp()
      })
    );

    await assertSucceeds(
      updateDoc(prefRef, {
        eyeCareLevel: 5,
        soundEnabled: false,
        updatedAt: serverTimestamp()
      })
    );
  });

  it("denies unknown collections via catch-all rule", async () => {
    const aliceDb = testEnv.authenticatedContext("alice").firestore(DATABASE_ID);
    await assertFails(getDoc(doc(aliceDb, "secrets", "config")));
    await assertFails(setDoc(doc(aliceDb, "users", "alice", "extra", "x"), { ok: true }));
  });
});
