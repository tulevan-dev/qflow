import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;
import java.util.Set;

public class GenerateDevRsaKey {
    private static final String USAGE =
            "Usage: java tools/keys/GenerateDevRsaKey.java [--out-dir <dir>] [--kid <kid>] [--force]";
    private static final Base64.Encoder PEM_ENCODER = Base64.getMimeEncoder(64, new byte[] {'\n'});

    public static void main(String[] args) {
        try {
            Options options = Options.parse(args);
            generate(options);
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.err.println(USAGE);
            System.exit(2);
        } catch (FileAlreadyExistsException e) {
            System.err.println("Key file already exists: " + e.getFile() + ". Use --force to replace it.");
            System.exit(1);
        } catch (IOException | GeneralSecurityException e) {
            System.err.println("Could not generate development RSA keys: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void generate(Options options) throws IOException, GeneralSecurityException {
        Path directory = Files.createDirectories(options.outDir().toAbsolutePath().normalize());
        Path privateKey = directory.resolve("jwt-signing.pem");
        Path publicKey = directory.resolve("jwt-signing.pub.pem");
        checkDestination(privateKey, options.force());
        checkDestination(publicKey, options.force());

        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var keys = generator.generateKeyPair();

        Path stagedPrivate = createOwnerOnlyFile(directory);
        try {
            Path stagedPublic = createOwnerOnlyFile(directory);
            try {
                Files.writeString(stagedPrivate, pem("PRIVATE KEY", keys.getPrivate().getEncoded()));
                Files.writeString(stagedPublic, pem("PUBLIC KEY", keys.getPublic().getEncoded()));
                publish(stagedPublic, publicKey, options.force());
                try {
                    publish(stagedPrivate, privateKey, options.force());
                } catch (IOException e) {
                    if (!options.force()) {
                        Files.deleteIfExists(publicKey);
                    }
                    throw e;
                }
            } finally {
                Files.deleteIfExists(stagedPublic);
            }
        } finally {
            Files.deleteIfExists(stagedPrivate);
        }

        System.out.println("Private key: " + privateKey);
        System.out.println("Public key:  " + publicKey);
        System.out.println("PowerShell:");
        System.out.println("$env:JWT_SIGNING_KEY_ID = " + powerShellQuote(options.kid()));
        System.out.println("$env:JWT_SIGNING_PRIVATE_KEY = " + powerShellQuote(privateKey.toString()));
        System.out.println("Bash:");
        System.out.println("export JWT_SIGNING_KEY_ID=" + bashQuote(options.kid()));
        System.out.println("export JWT_SIGNING_PRIVATE_KEY=" + bashQuote(privateKey.toString()));
    }

    private static void checkDestination(Path file, boolean force) throws IOException {
        if (!Files.exists(file, NOFOLLOW_LINKS)) {
            return;
        }
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) {
            throw new IOException("Output path is not a regular file: " + file);
        }
        if (!force) {
            throw new FileAlreadyExistsException(file.toString());
        }
    }

    private static Path createOwnerOnlyFile(Path directory) throws IOException {
        if (Files.getFileStore(directory).supportsFileAttributeView(PosixFileAttributeView.class)) {
            var ownerOnly = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"));
            return Files.createTempFile(directory, ".jwt-", ".pem", ownerOnly);
        }

        Path file = Files.createTempFile(directory, ".jwt-", ".pem");
        try {
            var acl = Files.getFileAttributeView(file, AclFileAttributeView.class);
            if (acl == null) {
                throw new IOException("File system does not support owner-only key permissions: " + directory);
            }
            var ownerOnly = AclEntry.newBuilder()
                    .setType(AclEntryType.ALLOW)
                    .setPrincipal(acl.getOwner())
                    .setPermissions(Set.of(AclEntryPermission.values()))
                    .build();
            acl.setAcl(List.of(ownerOnly));
            return file;
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(file);
            throw e;
        }
    }

    private static void publish(Path staged, Path target, boolean force) throws IOException {
        if (force) {
            Files.move(staged, target, StandardCopyOption.REPLACE_EXISTING);
        } else {
            Files.move(staged, target);
        }
    }

    private static String pem(String label, byte[] encoded) {
        return "-----BEGIN " + label + "-----\n" + PEM_ENCODER.encodeToString(encoded)
                + "\n-----END " + label + "-----\n";
    }

    private static String powerShellQuote(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    private static String bashQuote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private record Options(Path outDir, String kid, boolean force) {
        private static Options parse(String[] args) {
            Path outDir = Path.of(".local", "keys");
            String kid = "dev-rsa-1";
            boolean force = false;
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--out-dir" -> outDir = Path.of(valueAfter(args, ++i));
                    case "--kid" -> kid = valueAfter(args, ++i);
                    case "--force" -> force = true;
                    default -> throw new IllegalArgumentException("Unknown option: " + args[i]);
                }
            }
            return new Options(outDir, kid, force);
        }

        private static String valueAfter(String[] args, int index) {
            if (index == args.length || args[index].isBlank() || args[index].startsWith("--")) {
                throw new IllegalArgumentException("Missing value for " + args[index - 1]);
            }
            return args[index];
        }
    }
}
