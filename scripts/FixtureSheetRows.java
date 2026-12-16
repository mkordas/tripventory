import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.imageio.ImageIO;

// Independent CI implementation of the fixture contact-sheet row hash protocol.
// No third-party image dependencies; Java is already pinned by the workflow.
class FixtureSheetRows {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Usage: FixtureSheetRows <png> <registry>");
        var rows = Files.readAllLines(Path.of(args[1])).stream()
            .filter(line -> !line.isBlank() && !line.startsWith("#")).toList();
        if (rows.isEmpty() || !rows.getFirst().startsWith("art_key\t")) {
            throw new IllegalArgumentException("Invalid fixture registry header");
        }
        var keys = rows.stream().skip(1).map(line -> line.split("\t", -1)[0]).toList();
        if (keys.stream().distinct().count() != keys.size()) throw new IllegalArgumentException("Duplicate row");
        var image = ImageIO.read(Path.of(args[0]).toFile());
        if (image == null || image.getHeight() != 68 + Math.max(1, keys.size()) * 148) {
            throw new IllegalArgumentException("Unexpected fixture sheet height");
        }
        var bytes = new byte[image.getWidth() * 4];
        for (int i = 0; i < keys.size(); i++) {
            var digest = MessageDigest.getInstance("SHA-256");
            int startY = 56 + 148 * i;
            for (int y = startY; y < startY + 140; y++) {
                for (int x = 0; x < image.getWidth(); x++) {
                    int argb = image.getRGB(x, y);
                    int off = x * 4;
                    bytes[off] = (byte) (argb >>> 16);
                    bytes[off + 1] = (byte) (argb >>> 8);
                    bytes[off + 2] = (byte) argb;
                    bytes[off + 3] = (byte) (argb >>> 24);
                }
                digest.update(bytes);
            }
            System.out.println(keys.get(i) + "\t" + HexFormat.of().formatHex(digest.digest()));
        }
    }
}
