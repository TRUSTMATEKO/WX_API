import java.io.EOFException;
import java.io.IOException;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.SecureRandom;
import java.security.spec.RSAPublicKeySpec;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import javax.crypto.Cipher;

/** JDK 17에서 전문코드와 선택 인자 test|prod를 받아 실시간 전문을 전송한다. */
public final class HyphenTest {

    // HYPHEN 송신 대상 주소와 포트다.
    private static final String HYPHEN_TEST_REALTIME_IP   = "121.138.30.31";
    private static final String HYPHEN_PROD_REALTIME_IP   = "121.138.30.10";
    private static final int    HYPHEN_TEST_REALTIME_PORT = 19238;
    private static final int    HYPHEN_PROD_REALTIME_PORT = 19237;

    private static final String BANK_CODE      = "035"; // 업무개시·잔액조회용 HQ_ACCNT.bankCd, 3자리
    private static final String COMPANY_CODE   = "03551891"; // 업무개시·잔액조회용 HQ_ACCNT.acqId, KSC5601 최대 8바이트
    private static final String MASTER_ACCOUNT = "700103112545"; // 잔액조회용 HQ_ACCNT.accntNo, 최대 15자리
    private static final String KEY2           = "kkUR3MirWa3ADC12"; // 기관에서 발급한 인증값
    private static final String SEQUENCE       = "000000";

    private static final String FCS_COMPANY_CODE  = "FCS29212"; // 예금주조회용 FCS 업체코드
    private static final String FCS_HEADER_BANK  = "099";
    private static final String HOLDER_BANK_CODE = "020";
    private static final String HOLDER_ACCOUNT   = "1002735519320";

    // 기존 HYPHEN 암호화 및 통신 규격에 사용하는 값이다.
    private static final String FIRM_SERVICE_CODE = "6000";
    private static final String FCS_SERVICE_CODE  = "5000";
    private static final String RSA_TRANSFORM     = "RSA/ECB/PKCS1Padding";
    private static final String RSA_MODULUS       = "d4846c2b8228dddfab9e614da2a324c1cc7b29d848cc005624d3a09667a2aab9073290bace6aa536ddceb3c47ddda78d9954da06c83aa65b939c5ec773a3787e71bec5a1c077bb446c06b393d2537967645d386b4b0b4ec21372fdc728c56693028c1c3915c1c4279793eb3dccefd6bf49b86cc7d88a47b0d44aba9e73750fcd";
    private static final BigInteger RSA_EXPONENT  = BigInteger.valueOf(65537);
    private static final String SEED_IV_HEX       = "00000000000000000000000000000000";
    private static final String ENVELOPE_PREFIX   = "01292";
    private static final int    CONNECT_TIMEOUT   = 3_000;
    private static final int    READ_TIMEOUT      = 15_000;

    private static final int HEADER_SIZE = 100;
    private static final int BODY_SIZE   = 200;
    private static final int BLOCK_SIZE  = 16;
    private static final Charset TEXT    = Charset.forName("KSC5601");
    private static final Charset ASCII   = StandardCharsets.US_ASCII;
    private static final HexFormat HEX   = HexFormat.of().withUpperCase();
    private static final SecureRandom RANDOM     = new SecureRandom();
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HHmmss", Locale.ROOT);
    private static final DateTimeFormatter MONTH_DAY = DateTimeFormatter.ofPattern("MMdd", Locale.ROOT);

    public static void main(String[] args) throws IOException, GeneralSecurityException {

        if (args.length == 0 || args.length > 2 || !args[0].matches("0800100|0600300|0600400")
                || (args.length == 2 && !args[1].matches("test|prod"))) {
            System.out.println("사용법: java doc/HyphenTest.java <0800100|0600300|0600400> [test|prod]");
            return;
        }

        boolean production = args.length == 2 && "prod".equals(args[1]);
        InetSocketAddress destination = destination(production);

        String  code    = args[0];
        boolean balance = "0600300".equals(code);
        boolean holder  = "0600400".equals(code);
        String  bank    = holder ? FCS_HEADER_BANK : BANK_CODE;
        String  company = holder ? FCS_COMPANY_CODE : COMPANY_CODE;
        validateSettings(code, balance, holder, bank, company);

        LocalDateTime time = LocalDateTime.now();
        byte[] header      = commonHeader(code, bank, company, time);
        byte[] body        = messageBody(code, time);
        String service     = company.startsWith("FCS") ? FCS_SERVICE_CODE : FIRM_SERVICE_CODE;
        byte[] prefix      = (service + KEY2).getBytes(ASCII);
        byte[] plain       = concat(prefix, header, body);

        byte[] key = new byte[BLOCK_SIZE];
        RANDOM.nextBytes(key);
        Seed seed = new Seed(key);
        byte[] cipherBody = seed.encrypt(plain);
        byte[] wire = requestWire(key, cipherBody);

        dumpText("요청 공통 전문", header);
        dumpText("요청 개별 전문", visibleMessage(body, code, 0));
        byte[] visiblePlain = visibleMessage(plain, code, prefix.length + HEADER_SIZE);
        Arrays.fill(visiblePlain, service.length(), prefix.length, (byte) '*');
        dumpText("암호화 전 SEED 입력 (인증값·계좌번호 마스킹)", visiblePlain);
        dumpHex("암호화 후 SEED 본문", cipherBody);
        dumpHex("송신 TCP 전체 바이트 " + destination.getHostString() + ":" + destination.getPort(), wire);

        byte[] received = exchange(destination, wire);
        dumpHex("수신 TCP 전체 바이트", received);
        byte[] cipherResponse = Arrays.copyOfRange(received, 4, received.length);
        dumpHex("복호화 전 SEED 응답", cipherResponse);
        byte[] response = seed.decrypt(cipherResponse);
        byte[] visibleResponse = visibleMessage(response, code, HEADER_SIZE);
        dumpText("복호화 후 응답 전문", visibleResponse);

        if (response.length < HEADER_SIZE) {
            throw new IOException("응답 공통 전문 길이가 100바이트보다 짧습니다.");
        }
        System.out.printf("응답 전문코드=%s, 일련번호=%s, 기관응답코드=%s, 은행응답코드=%s%n",
                field(response, 19, 7), field(response, 27, 6), field(response, 47, 4), field(response, 51, 4));
        if (balance && response.length >= 181 && "0000".equals(field(response, 51, 4))) {
            String sign = field(response, 115, 1);
            System.out.printf("현재잔액=%s%s, 지급가능잔액=%s%s%n",
                    sign, field(response, 116, 13), sign, field(response, 168, 13));
        }
        if (holder && response.length >= 144 && "0000".equals(field(response, 51, 4))) {
            System.out.printf("예금주=%s%n", field(response, 122, 22));
        }
    }

    /** 선택한 전문에 필요한 설정 중 누락되거나 형식이 맞지 않는 항목을 알린다. */
    private static void validateSettings(String code, boolean balance, boolean holder, String bank, String company) {

        var invalidList = new ArrayList<String>();
        if (!bank.matches("[0-9]{3}")) {
            invalidList.add(holder ? "FCS_HEADER_BANK(숫자 3자리)" : "BANK_CODE(숫자 3자리)");
        }
        if (company.isBlank() || !TEXT.newEncoder().canEncode(company) || company.getBytes(TEXT).length > 8
                || (holder && !company.startsWith("FCS"))) {
            invalidList.add(holder ? "FCS_COMPANY_CODE(FCS로 시작, 최대 8바이트)" : "COMPANY_CODE(최대 8바이트)");
        }
        if (!KEY2.matches("[!-~]+")) {
            invalidList.add("KEY2");
        }
        if (balance && !MASTER_ACCOUNT.matches("[0-9]{1,15}")) {
            invalidList.add("MASTER_ACCOUNT(숫자 1~15자리)");
        }
        if (holder && !HOLDER_BANK_CODE.matches("[0-9]{3}")) {
            invalidList.add("HOLDER_BANK_CODE(숫자 3자리)");
        }
        if (holder && !HOLDER_ACCOUNT.matches("[0-9]{1,16}")) {
            invalidList.add("HOLDER_ACCOUNT(숫자 1~16자리)");
        }
        if (!invalidList.isEmpty()) {
            throw new IllegalArgumentException(code + " 전문 설정을 확인하세요. " + String.join(", ", invalidList));
        }
    }

    /** 개발 또는 운영의 HYPHEN 실시간 주소를 고른다. */
    private static InetSocketAddress destination(boolean production) {

        String host = production ? HYPHEN_PROD_REALTIME_IP : HYPHEN_TEST_REALTIME_IP;
        int    port = production ? HYPHEN_PROD_REALTIME_PORT : HYPHEN_TEST_REALTIME_PORT;
        return new InetSocketAddress(host, port);
    }

    /** 공통 전문의 필드 위치와 공백·숫자 패딩을 적용한다. */
    private static byte[] commonHeader(String code, String bankCode, String companyCode, LocalDateTime time) {

        byte[] header = new byte[HEADER_SIZE];
        Arrays.fill(header, (byte) ' ');
        put(header, 9, companyCode);
        put(header, 17, bankCode.substring(1));
        put(header, 19, code);
        put(header, 26, "1");
        put(header, 27, SEQUENCE);
        put(header, 33, time.toLocalDate().format(DateTimeFormatter.BASIC_ISO_DATE));
        put(header, 41, time.toLocalTime().format(CLOCK));
        put(header, 63, "000000");
        put(header, 84, bankCode);
        return header;
    }

    /** 전문코드에 맞는 개별 전문의 필드를 채운다. */
    private static byte[] messageBody(String code, LocalDateTime time) {

        byte[] body = new byte[BODY_SIZE];
        Arrays.fill(body, (byte) ' ');
        switch (code) {
            case "0600300" -> {
                put(body, 0, MASTER_ACCOUNT);
                Arrays.fill(body, 16, 81, (byte) '0');
            }
            case "0600400" -> {
                put(body, 0, time.toLocalDate().format(MONTH_DAY));
                put(body, 6, HOLDER_ACCOUNT);
                put(body, 79, HOLDER_BANK_CODE);
                Arrays.fill(body, 82, 95, (byte) '0');
            }
        }
        return body;
    }

    /** RSA로 세션키를 감싸고 SEED 암호문을 송신 프레임에 넣는다. */
    private static byte[] requestWire(byte[] key, byte[] cipherBody) throws GeneralSecurityException {

        if (cipherBody.length > 9_999) {
            throw new IllegalArgumentException("송신 암호문 길이가 4자리 범위를 벗어났습니다.");
        }
        var spec = new RSAPublicKeySpec(new BigInteger(RSA_MODULUS, 16), RSA_EXPONENT);
        var publicKey = KeyFactory.getInstance("RSA").generatePublic(spec);
        Cipher rsa = Cipher.getInstance(RSA_TRANSFORM);
        rsa.init(Cipher.ENCRYPT_MODE, publicKey);
        byte[] encryptedKey = rsa.doFinal(key);
        byte[] length = String.format(Locale.ROOT, "%04d", cipherBody.length).getBytes(ASCII);
        return concat(ENVELOPE_PREFIX.getBytes(ASCII), encryptedKey, length, cipherBody);
    }

    /** 길이 헤더와 본문을 소켓에서 정확한 바이트 수만큼 읽는다. */
    private static byte[] exchange(InetSocketAddress destination, byte[] wire) throws IOException {

        try (Socket socket = new Socket()) {
            socket.setTcpNoDelay(true);
            socket.connect(destination, CONNECT_TIMEOUT);
            socket.setSoTimeout(READ_TIMEOUT);
            socket.getOutputStream().write(wire);
            socket.getOutputStream().flush();
            System.out.printf("TCP 송신 완료 %s -> %s (%d바이트)%n",
                    socket.getLocalSocketAddress(), socket.getRemoteSocketAddress(), wire.length);

            var input = socket.getInputStream();
            byte[] header = input.readNBytes(4);
            if (header.length < 4) {
                if (header.length > 0) {
                    dumpHex("수신 TCP 길이 헤더 일부", header);
                }
                throw new EOFException("응답 길이 헤더를 수신하는 중 연결이 종료되었습니다. 수신 " + header.length + "/4바이트");
            }
            String lengthText = new String(header, ASCII);
            if (!lengthText.matches("[0-9]{4}")) {
                dumpHex("수신 TCP 길이 헤더", header);
                throw new IOException("응답 길이 헤더가 숫자 4자리가 아닙니다.");
            }
            int length = Integer.parseInt(lengthText);
            if (length == 0 || length % BLOCK_SIZE != 0) {
                dumpHex("수신 TCP 길이 헤더", header);
                throw new IOException("응답 암호문 길이가 SEED 블록 크기에 맞지 않습니다.");
            }
            byte[] payload = input.readNBytes(length);
            if (payload.length < length) {
                dumpHex("수신 TCP 일부", concat(header, payload));
                throw new EOFException("응답 본문을 수신하는 중 연결이 종료되었습니다. 수신 " + payload.length + "/" + length + "바이트");
            }
            return concat(header, payload);
        }
    }

    private static byte[] visibleMessage(byte[] bytes, String code, int bodyOffset) {

        byte[] visible = bytes.clone();
        switch (code) {
            case "0600300" -> mask(visible, bodyOffset, 15);
            case "0600400" -> {
                mask(visible, bodyOffset + 6, 16);
                mask(visible, bodyOffset + 59, 20);
            }
        }
        return visible;
    }

    private static void mask(byte[] bytes, int offset, int length) {

        if (offset < bytes.length) {
            Arrays.fill(bytes, offset, Math.min(offset + length, bytes.length), (byte) '*');
        }
    }

    private static void put(byte[] target, int offset, String value) {

        byte[] encoded = value.getBytes(TEXT);
        System.arraycopy(encoded, 0, target, offset, encoded.length);
    }

    private static String field(byte[] packet, int offset, int length) {

        return new String(packet, offset, length, TEXT).trim();
    }

    private static byte[] concat(byte[]... parts) {

        int length = 0;
        for (byte[] part : parts) {
            length += part.length;
        }
        ByteBuffer buffer = ByteBuffer.allocate(length);
        for (byte[] part : parts) {
            buffer.put(part);
        }
        return buffer.array();
    }

    private static void dumpText(String label, byte[] bytes) {

        System.out.printf("[%s] %d바이트%nTEXT |%s|%nHEX  %s%n", label, bytes.length, new String(bytes, TEXT),
                HEX.formatHex(bytes));
    }

    private static void dumpHex(String label, byte[] bytes) {

        System.out.printf("[%s] %d바이트%nHEX  %s%n", label, bytes.length, HEX.formatHex(bytes));
    }

    /** JDK 외부 프로바이더 없이 사용하는 SEED-128/CBC 구현이다. */
    private static final class Seed {

        // SEED의 확장 치환표 두 개를 저장한다. 나머지 표는 16비트 회전으로 구한다.
        private static final int[] SS0 = {
            0x2989A1A8, 0x05858184, 0x16C6D2D4, 0x13C3D3D0, 0x14445054, 0x1D0D111C, 0x2C8CA0AC, 0x25052124,
            0x1D4D515C, 0x03434340, 0x18081018, 0x1E0E121C, 0x11415150, 0x3CCCF0FC, 0x0ACAC2C8, 0x23436360,
            0x28082028, 0x04444044, 0x20002020, 0x1D8D919C, 0x20C0E0E0, 0x22C2E2E0, 0x08C8C0C8, 0x17071314,
            0x2585A1A4, 0x0F8F838C, 0x03030300, 0x3B4B7378, 0x3B8BB3B8, 0x13031310, 0x12C2D2D0, 0x2ECEE2EC,
            0x30407070, 0x0C8C808C, 0x3F0F333C, 0x2888A0A8, 0x32023230, 0x1DCDD1DC, 0x36C6F2F4, 0x34447074,
            0x2CCCE0EC, 0x15859194, 0x0B0B0308, 0x17475354, 0x1C4C505C, 0x1B4B5358, 0x3D8DB1BC, 0x01010100,
            0x24042024, 0x1C0C101C, 0x33437370, 0x18889098, 0x10001010, 0x0CCCC0CC, 0x32C2F2F0, 0x19C9D1D8,
            0x2C0C202C, 0x27C7E3E4, 0x32427270, 0x03838380, 0x1B8B9398, 0x11C1D1D0, 0x06868284, 0x09C9C1C8,
            0x20406060, 0x10405050, 0x2383A3A0, 0x2BCBE3E8, 0x0D0D010C, 0x3686B2B4, 0x1E8E929C, 0x0F4F434C,
            0x3787B3B4, 0x1A4A5258, 0x06C6C2C4, 0x38487078, 0x2686A2A4, 0x12021210, 0x2F8FA3AC, 0x15C5D1D4,
            0x21416160, 0x03C3C3C0, 0x3484B0B4, 0x01414140, 0x12425250, 0x3D4D717C, 0x0D8D818C, 0x08080008,
            0x1F0F131C, 0x19899198, 0x00000000, 0x19091118, 0x04040004, 0x13435350, 0x37C7F3F4, 0x21C1E1E0,
            0x3DCDF1FC, 0x36467274, 0x2F0F232C, 0x27072324, 0x3080B0B0, 0x0B8B8388, 0x0E0E020C, 0x2B8BA3A8,
            0x2282A2A0, 0x2E4E626C, 0x13839390, 0x0D4D414C, 0x29496168, 0x3C4C707C, 0x09090108, 0x0A0A0208,
            0x3F8FB3BC, 0x2FCFE3EC, 0x33C3F3F0, 0x05C5C1C4, 0x07878384, 0x14041014, 0x3ECEF2FC, 0x24446064,
            0x1ECED2DC, 0x2E0E222C, 0x0B4B4348, 0x1A0A1218, 0x06060204, 0x21012120, 0x2B4B6368, 0x26466264,
            0x02020200, 0x35C5F1F4, 0x12829290, 0x0A8A8288, 0x0C0C000C, 0x3383B3B0, 0x3E4E727C, 0x10C0D0D0,
            0x3A4A7278, 0x07474344, 0x16869294, 0x25C5E1E4, 0x26062224, 0x00808080, 0x2D8DA1AC, 0x1FCFD3DC,
            0x2181A1A0, 0x30003030, 0x37073334, 0x2E8EA2AC, 0x36063234, 0x15051114, 0x22022220, 0x38083038,
            0x34C4F0F4, 0x2787A3A4, 0x05454144, 0x0C4C404C, 0x01818180, 0x29C9E1E8, 0x04848084, 0x17879394,
            0x35053134, 0x0BCBC3C8, 0x0ECEC2CC, 0x3C0C303C, 0x31417170, 0x11011110, 0x07C7C3C4, 0x09898188,
            0x35457174, 0x3BCBF3F8, 0x1ACAD2D8, 0x38C8F0F8, 0x14849094, 0x19495158, 0x02828280, 0x04C4C0C4,
            0x3FCFF3FC, 0x09494148, 0x39093138, 0x27476364, 0x00C0C0C0, 0x0FCFC3CC, 0x17C7D3D4, 0x3888B0B8,
            0x0F0F030C, 0x0E8E828C, 0x02424240, 0x23032320, 0x11819190, 0x2C4C606C, 0x1BCBD3D8, 0x2484A0A4,
            0x34043034, 0x31C1F1F0, 0x08484048, 0x02C2C2C0, 0x2F4F636C, 0x3D0D313C, 0x2D0D212C, 0x00404040,
            0x3E8EB2BC, 0x3E0E323C, 0x3C8CB0BC, 0x01C1C1C0, 0x2A8AA2A8, 0x3A8AB2B8, 0x0E4E424C, 0x15455154,
            0x3B0B3338, 0x1CCCD0DC, 0x28486068, 0x3F4F737C, 0x1C8C909C, 0x18C8D0D8, 0x0A4A4248, 0x16465254,
            0x37477374, 0x2080A0A0, 0x2DCDE1EC, 0x06464244, 0x3585B1B4, 0x2B0B2328, 0x25456164, 0x3ACAF2F8,
            0x23C3E3E0, 0x3989B1B8, 0x3181B1B0, 0x1F8F939C, 0x1E4E525C, 0x39C9F1F8, 0x26C6E2E4, 0x3282B2B0,
            0x31013130, 0x2ACAE2E8, 0x2D4D616C, 0x1F4F535C, 0x24C4E0E4, 0x30C0F0F0, 0x0DCDC1CC, 0x08888088,
            0x16061214, 0x3A0A3238, 0x18485058, 0x14C4D0D4, 0x22426260, 0x29092128, 0x07070304, 0x33033330,
            0x28C8E0E8, 0x1B0B1318, 0x05050104, 0x39497178, 0x10809090, 0x2A4A6268, 0x2A0A2228, 0x1A8A9298
        };

        private static final int[] SS1 = {
            0x38380830, 0xE828C8E0, 0x2C2D0D21, 0xA42686A2, 0xCC0FCFC3, 0xDC1ECED2, 0xB03383B3, 0xB83888B0,
            0xAC2F8FA3, 0x60204060, 0x54154551, 0xC407C7C3, 0x44044440, 0x6C2F4F63, 0x682B4B63, 0x581B4B53,
            0xC003C3C3, 0x60224262, 0x30330333, 0xB43585B1, 0x28290921, 0xA02080A0, 0xE022C2E2, 0xA42787A3,
            0xD013C3D3, 0x90118191, 0x10110111, 0x04060602, 0x1C1C0C10, 0xBC3C8CB0, 0x34360632, 0x480B4B43,
            0xEC2FCFE3, 0x88088880, 0x6C2C4C60, 0xA82888A0, 0x14170713, 0xC404C4C0, 0x14160612, 0xF434C4F0,
            0xC002C2C2, 0x44054541, 0xE021C1E1, 0xD416C6D2, 0x3C3F0F33, 0x3C3D0D31, 0x8C0E8E82, 0x98188890,
            0x28280820, 0x4C0E4E42, 0xF436C6F2, 0x3C3E0E32, 0xA42585A1, 0xF839C9F1, 0x0C0D0D01, 0xDC1FCFD3,
            0xD818C8D0, 0x282B0B23, 0x64264662, 0x783A4A72, 0x24270723, 0x2C2F0F23, 0xF031C1F1, 0x70324272,
            0x40024242, 0xD414C4D0, 0x40014141, 0xC000C0C0, 0x70334373, 0x64274763, 0xAC2C8CA0, 0x880B8B83,
            0xF437C7F3, 0xAC2D8DA1, 0x80008080, 0x1C1F0F13, 0xC80ACAC2, 0x2C2C0C20, 0xA82A8AA2, 0x34340430,
            0xD012C2D2, 0x080B0B03, 0xEC2ECEE2, 0xE829C9E1, 0x5C1D4D51, 0x94148490, 0x18180810, 0xF838C8F0,
            0x54174753, 0xAC2E8EA2, 0x08080800, 0xC405C5C1, 0x10130313, 0xCC0DCDC1, 0x84068682, 0xB83989B1,
            0xFC3FCFF3, 0x7C3D4D71, 0xC001C1C1, 0x30310131, 0xF435C5F1, 0x880A8A82, 0x682A4A62, 0xB03181B1,
            0xD011C1D1, 0x20200020, 0xD417C7D3, 0x00020202, 0x20220222, 0x04040400, 0x68284860, 0x70314171,
            0x04070703, 0xD81BCBD3, 0x9C1D8D91, 0x98198991, 0x60214161, 0xBC3E8EB2, 0xE426C6E2, 0x58194951,
            0xDC1DCDD1, 0x50114151, 0x90108090, 0xDC1CCCD0, 0x981A8A92, 0xA02383A3, 0xA82B8BA3, 0xD010C0D0,
            0x80018181, 0x0C0F0F03, 0x44074743, 0x181A0A12, 0xE023C3E3, 0xEC2CCCE0, 0x8C0D8D81, 0xBC3F8FB3,
            0x94168692, 0x783B4B73, 0x5C1C4C50, 0xA02282A2, 0xA02181A1, 0x60234363, 0x20230323, 0x4C0D4D41,
            0xC808C8C0, 0x9C1E8E92, 0x9C1C8C90, 0x383A0A32, 0x0C0C0C00, 0x2C2E0E22, 0xB83A8AB2, 0x6C2E4E62,
            0x9C1F8F93, 0x581A4A52, 0xF032C2F2, 0x90128292, 0xF033C3F3, 0x48094941, 0x78384870, 0xCC0CCCC0,
            0x14150511, 0xF83BCBF3, 0x70304070, 0x74354571, 0x7C3F4F73, 0x34350531, 0x10100010, 0x00030303,
            0x64244460, 0x6C2D4D61, 0xC406C6C2, 0x74344470, 0xD415C5D1, 0xB43484B0, 0xE82ACAE2, 0x08090901,
            0x74364672, 0x18190911, 0xFC3ECEF2, 0x40004040, 0x10120212, 0xE020C0E0, 0xBC3D8DB1, 0x04050501,
            0xF83ACAF2, 0x00010101, 0xF030C0F0, 0x282A0A22, 0x5C1E4E52, 0xA82989A1, 0x54164652, 0x40034343,
            0x84058581, 0x14140410, 0x88098981, 0x981B8B93, 0xB03080B0, 0xE425C5E1, 0x48084840, 0x78394971,
            0x94178793, 0xFC3CCCF0, 0x1C1E0E12, 0x80028282, 0x20210121, 0x8C0C8C80, 0x181B0B13, 0x5C1F4F53,
            0x74374773, 0x54144450, 0xB03282B2, 0x1C1D0D11, 0x24250521, 0x4C0F4F43, 0x00000000, 0x44064642,
            0xEC2DCDE1, 0x58184850, 0x50124252, 0xE82BCBE3, 0x7C3E4E72, 0xD81ACAD2, 0xC809C9C1, 0xFC3DCDF1,
            0x30300030, 0x94158591, 0x64254561, 0x3C3C0C30, 0xB43686B2, 0xE424C4E0, 0xB83B8BB3, 0x7C3C4C70,
            0x0C0E0E02, 0x50104050, 0x38390931, 0x24260622, 0x30320232, 0x84048480, 0x68294961, 0x90138393,
            0x34370733, 0xE427C7E3, 0x24240420, 0xA42484A0, 0xC80BCBC3, 0x50134353, 0x080A0A02, 0x84078783,
            0xD819C9D1, 0x4C0C4C40, 0x80038383, 0x8C0F8F83, 0xCC0ECEC2, 0x383B0B33, 0x480A4A42, 0xB43787B3
        };

        private final int[] roundKeys = new int[32];
        private final byte[] iv = HEX.parseHex(SEED_IV_HEX);

        private Seed(byte[] key) {

            ByteBuffer words = ByteBuffer.wrap(key);
            long left  = words.getLong();
            long right = words.getLong();
            for (int round = 0; round < 16; round++) {
                int constant = Integer.rotateLeft(0x9E3779B9, round);
                roundKeys[2 * round]     = mix((int) (left >>> 32) + (int) (right >>> 32) - constant);
                roundKeys[2 * round + 1] = mix((int) left - (int) right + constant);
                if (round % 2 == 0) {
                    left = Long.rotateRight(left, 8);
                } else {
                    right = Long.rotateLeft(right, 8);
                }
            }
        }

        private byte[] encrypt(byte[] plain) {

            int padding = BLOCK_SIZE - plain.length % BLOCK_SIZE;
            byte[] input = Arrays.copyOf(plain, plain.length + padding);
            Arrays.fill(input, plain.length, input.length, (byte) padding);
            byte[] output = new byte[input.length];
            byte[] previous = iv.clone();
            for (int offset = 0; offset < input.length; offset += BLOCK_SIZE) {
                for (int index = 0; index < BLOCK_SIZE; index++) {
                    input[offset + index] ^= previous[index];
                }
                transformBlock(input, output, offset, false);
                System.arraycopy(output, offset, previous, 0, BLOCK_SIZE);
            }
            return output;
        }

        private byte[] decrypt(byte[] input) throws IOException {

            if (input.length == 0 || input.length % BLOCK_SIZE != 0) {
                throw new IOException("SEED 응답의 블록 길이가 잘못되었습니다.");
            }
            byte[] output = new byte[input.length];
            byte[] previous = iv.clone();
            for (int offset = 0; offset < input.length; offset += BLOCK_SIZE) {
                transformBlock(input, output, offset, true);
                for (int index = 0; index < BLOCK_SIZE; index++) {
                    output[offset + index] ^= previous[index];
                }
                System.arraycopy(input, offset, previous, 0, BLOCK_SIZE);
            }
            int padding = Byte.toUnsignedInt(output[output.length - 1]);
            if (padding < 1 || padding > BLOCK_SIZE) {
                throw new IOException("SEED 응답의 패딩이 잘못되었습니다.");
            }
            for (int index = output.length - padding; index < output.length; index++) {
                if (output[index] != padding) {
                    throw new IOException("SEED 응답의 패딩이 잘못되었습니다.");
                }
            }
            return Arrays.copyOf(output, output.length - padding);
        }

        private void transformBlock(byte[] input, byte[] output, int offset, boolean decrypt) {

            ByteBuffer block = ByteBuffer.wrap(input, offset, BLOCK_SIZE);
            int left0  = block.getInt();
            int left1  = block.getInt();
            int right0 = block.getInt();
            int right1 = block.getInt();
            for (int round = 0; round < 16; round++) {
                int keyIndex = 2 * (decrypt ? 15 - round : round);
                int first = right0 ^ roundKeys[keyIndex];
                int second = mix(first ^ right1 ^ roundKeys[keyIndex + 1]);
                first = mix(first + second);
                second = mix(first + second);
                int next0 = left0 ^ (first + second);
                int next1 = left1 ^ second;
                left0  = right0;
                left1  = right1;
                right0 = next0;
                right1 = next1;
            }
            ByteBuffer.wrap(output, offset, BLOCK_SIZE).putInt(right0).putInt(right1).putInt(left0).putInt(left1);
        }

        private static int mix(int value) {

            return SS0[value & 0xff] ^ SS1[(value >>> 8) & 0xff]
                    ^ Integer.rotateLeft(SS0[(value >>> 16) & 0xff], 16)
                    ^ Integer.rotateLeft(SS1[value >>> 24], 16);
        }
    }
}
