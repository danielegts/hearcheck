package com.danielegts.hearcheck;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class ArchiveCheck {
    public static void main(String[] args) throws Exception {
        TestArchive.Profile profile = new TestArchive.Profile("Cuffie Bluetooth è");
        TestArchive.Test test = new TestArchive.Test(true);
        test.values.put("guided_position_1", 9);
        test.values.put(SessionMetrics.DATE, SessionCsv.date(1760000123456L));
        test.values.put(SessionMetrics.STEP, 2);
        test.values.put(SessionMetrics.THERAPY, "Il testo ha\nun a capo");
        test.values.put("trial_19_device", "USB");
        test.values.put("trial_19", -120);
        test.values.put("trial_19_audible_at_minimum", true);
        test.values.put("trial_28", Integer.MAX_VALUE);
        test.values.put("trial_28_limit", -12);
        profile.tests.add(test);
        profile.tests.add(new TestArchive.Test(false));
        TestArchive.Profile second = new TestArchive.Profile("Cuffie cavo");
        second.tests.add(new TestArchive.Test(false));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        TestArchive.write(out, Arrays.asList(profile, second));
        byte[] archive = out.toByteArray();
        List<TestArchive.Profile> imported = TestArchive.read(new ByteArrayInputStream(archive));
        check(imported.size() == 2 && imported.get(0).name.equals(profile.name), "profiles");
        check(imported.get(0).tests.size() == 2, "test count");
        check(imported.get(0).tests.get(0).shown && !imported.get(0).tests.get(1).shown, "overlay");
        check(imported.get(0).tests.get(0).values.equals(test.values), "answer data");

        ByteArrayOutputStream legacy = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(legacy)) {
            zip.putNextEntry(new ZipEntry("hearcheck.dat"));
            DataOutputStream data = new DataOutputStream(zip);
            data.writeInt(0x48435243);
            data.writeInt(1);
            data.writeInt(1);
            data.writeUTF("Legacy headphones");
            data.writeInt(1);
            data.writeBoolean(false);
            data.writeInt(1);
            data.writeUTF("trial_0");
            data.writeByte(1);
            data.writeInt(-36);
            zip.closeEntry();
        }
        check(TestArchive.read(new ByteArrayInputStream(legacy.toByteArray())).get(0).tests.get(0)
                .values.get("trial_0").equals(-36), "version 1 archives");
        reject(Arrays.copyOf(archive, 45));
        reject(new byte[]{1, 2, 3, 4});
        out.reset();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("../hearcheck.dat"));
            zip.write(new byte[]{1, 2, 3, 4});
        }
        reject(out.toByteArray());

        test.values.put("guided_position_1", -1);
        try {
            TestArchive.write(new ByteArrayOutputStream(), Collections.singletonList(profile));
            throw new AssertionError("Invalid position was written.");
        } catch (IOException expected) {
            // The invalid data is rejected before the archive is written.
        }
        System.out.println("PASS: HearCheck ZIP round trip, invalid fields, and malformed archives");
    }

    private static void reject(byte[] bytes) throws IOException {
        try {
            TestArchive.read(new ByteArrayInputStream(bytes));
            throw new AssertionError("Malformed archive was accepted.");
        } catch (IOException expected) {
            // No parsed data is returned.
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
