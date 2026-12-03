import kr.tx24.wx.hyphen.utils.HyphenPacket;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Arrays;
import java.util.Locale;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static kr.tx24.wx.hyphen.utils.HyphenPacket.*;

/** 시험용 WX_HYPHEN에 타행이체 불능명세 한 건을 보내는 기관 송신 샘플. */
public final class HyphenTransferNoti {

    // WX_HYPHEN 수신 주소와 소켓 타임아웃.
    private static final String HOST       = "112.175.17.242";
    private static final int    PORT       = 10034;
    private static final int    TIMEOUT_MS = 15_000;

    // 불능명세 요청·응답 전문번호와 정상 회신 코드.
    private static final String JOB_CODE          = "0400100";
    private static final String REPLY_JOB_CODE    = "0410100";
    private static final String SUCCESS_CODE      = "0000";

    // 시험 원거래와 일치시킬 값.
    private static final String ORIGINAL_TRX_DAY  = "20261204";        // 원거래일자 YYYYMMDD
    private static final String ORIGINAL_TRX_SEQ  = "000901";          // 원거래 전문번호 6자리
    private static final String BANK_CODE         = "004";             // 출금은행 코드 3자리
    private static final String PARENT_ACCOUNT    = "111111111111111"; // 모계좌 번호 최대 15자리
    private static final String RECV_BANK_CODE    = "020";             // 수취은행 코드 3자리
    private static final String RECV_ACCOUNT      = "222222222222222"; // 수취계좌 번호 최대 15자리
    private static final long   AMOUNT            = 12_000;            // 원거래 이체금액(원)

    // 은행에서 생성하는 이번 통지의 공통부.
    private static final String IDENTIFIER        = "";                // 식별코드 최대 9자리
    private static final String COMPANY_CODE      = "";                // 업체코드 최대 8자리
    private static final String NOTICE_COUNT      = "1";               // 통지 송신 횟수 1자리
    private static final String NOTICE_SEQ        = "000701";          // 통지 전문번호 6자리
    private static final String NOTICE_DAY        = "20261204";        // 통지 일자 YYYYMMDD
    private static final String NOTICE_TIME       = "100000";          // 통지 시각 HHmmss
    private static final String HEADER_RESULT     = "0000";            // 공통부 기관 응답코드
    private static final String BANK_RESULT       = "0000";            // 공통부 은행 응답코드
    private static final String BANK_TRX_SEQ      = "";                // 은행 전문번호 최대 15자리

    // 불능명세 본문. 기본값은 한 건 전액 불능을 가정한다.
    private static final String ACQ_RESULT_CODE   = "999";             // 기관 불능코드 3자리
    private static final long   SUCCESS_AMOUNT    = 0;                 // 정상 처리 금액(원)
    private static final long   FAILURE_AMOUNT    = 12_000;            // 처리 불능 금액(원)
    private static final String DIVISION_COUNT    = "01";              // 분할 처리 건수 2자리
    private static final String DIVISION_NUMBER   = "01";              // 분할 처리 번호 2자리
    private static final String OTHER_BANK_SEQ    = "000001";          // 타행 전문번호 6자리
    private static final long   ERROR_AMOUNT      = 12_000;            // 불능 통지 금액(원)

    /** 송신 결과를 종료 코드로 반환하고 TX24_LIB의 백그라운드 스레드를 종료한다. */
    public static void main(String[] args) {

        try {
            sendNotice();
        } catch (Exception failure) {
            System.err.printf("불능명세 송신 확인 실패 (%s) %s%n", failure.getClass().getSimpleName(), failure.getMessage());
            System.exit(1);
        }
        System.exit(0);
    }

    /** 클래스 상수로 요청을 만들고 암호화된 TCP 응답의 전문번호와 결과코드를 확인한다. */
    private static void sendNotice() throws Exception {

        HyphenPacket packet = new HyphenPacket();
        byte[]       frame  = packet.encode(buildNotice());
        byte[]       reply  = packet.decode(exchange(frame));

        String job        = digits(reply, JOB_OFFSET, JOB_WIDTH);
        String seq        = digits(reply, SEQ_OFFSET, SEQ_WIDTH);
        String result     = field(reply, RESULT_CODE_OFFSET, RESULT_CODE_WIDTH);
        String bankResult = field(reply, BANK_RESULT_CODE_OFFSET, BANK_RESULT_CODE_WIDTH);
        if (!REPLY_JOB_CODE.equals(job) || !NOTICE_SEQ.equals(seq)) {
            throw new IOException("응답 전문번호 또는 통지 일련번호가 요청과 일치하지 않습니다.");
        }
        System.out.printf("응답 전문=%s 통지 일련번호=%s 결과코드=%s 은행 결과코드=%s%n", job, seq, result, bankResult);
        if (!SUCCESS_CODE.equals(result) || !SUCCESS_CODE.equals(bankResult)) {
            throw new IOException("WX_HYPHEN이 불능명세를 정상 처리하지 않았습니다.");
        }
    }

    /** KRWHead와 KRW0400100의 바이트 위치에 공통부와 불능명세를 작성한다. */
    private static byte[] buildNotice() {

        LocalDate.parse(NOTICE_DAY, DateTimeFormatter.BASIC_ISO_DATE);
        LocalDate.parse(ORIGINAL_TRX_DAY, DateTimeFormatter.BASIC_ISO_DATE);
        LocalTime.parse(NOTICE_TIME, DateTimeFormatter.ofPattern("HHmmss", Locale.ROOT)
                .withResolverStyle(ResolverStyle.STRICT));
        if (AMOUNT <= 0 || !ACQ_RESULT_CODE.matches("[A-Za-z0-9]{3}") || "000".equals(ACQ_RESULT_CODE)) {
            throw new IllegalArgumentException("이체 원금 또는 기관 실패코드를 확인하세요.");
        }

        byte[] notice = new byte[PACKET_LENGTH];
        Arrays.fill(notice, (byte) ' ');
        put(notice, 0, 9, IDENTIFIER);
        put(notice, 9, 8, COMPANY_CODE);
        putDigits(notice, BANK_CODE_OFFSET, BANK_CODE_WIDTH, BANK_CODE);
        put(notice, 17, 2, BANK_CODE.substring(1));
        putDigits(notice, JOB_OFFSET, JOB_WIDTH, JOB_CODE);
        putDigits(notice, 26, 1, NOTICE_COUNT);
        putDigits(notice, SEQ_OFFSET, SEQ_WIDTH, NOTICE_SEQ);
        putDigits(notice, TRX_DAY_OFFSET, TRX_DAY_WIDTH, NOTICE_DAY);
        putDigits(notice, 41, 6, NOTICE_TIME);
        put(notice, RESULT_CODE_OFFSET, RESULT_CODE_WIDTH, HEADER_RESULT);
        put(notice, BANK_RESULT_CODE_OFFSET, BANK_RESULT_CODE_WIDTH, BANK_RESULT);
        putDigits(notice, ROOT_TRX_DAY_OFFSET, ROOT_TRX_DAY_WIDTH, ORIGINAL_TRX_DAY);
        putDigits(notice, 63, 6, ORIGINAL_TRX_SEQ);
        put(notice, 69, 15, BANK_TRX_SEQ);

        putDigits(notice, FAILURE_SEQ_OFFSET, FAILURE_SEQ_WIDTH, ORIGINAL_TRX_SEQ);
        putAccount(notice, PARENT_ACCOUNT_OFFSET, PARENT_ACCOUNT_WIDTH, PARENT_ACCOUNT);
        putAccount(notice, RECV_ACCOUNT_OFFSET, RECV_ACCOUNT_WIDTH, RECV_ACCOUNT);
        putAmount(notice, FAILURE_AMOUNT_OFFSET, FAILURE_AMOUNT_WIDTH, AMOUNT);
        putAmount(notice, 151, 13, SUCCESS_AMOUNT);
        putAmount(notice, 164, 13, FAILURE_AMOUNT);
        putDigits(notice, 177, 2, DIVISION_COUNT);
        putDigits(notice, 179, 2, DIVISION_NUMBER);
        putDigits(notice, 181, 6, OTHER_BANK_SEQ);
        putAmount(notice, 187, 9, ERROR_AMOUNT);
        put(notice, ACQ_RESULT_CODE_OFFSET, ACQ_RESULT_CODE_WIDTH, ACQ_RESULT_CODE);
        putDigits(notice, RECV_BANK_CODE_OFFSET, RECV_BANK_CODE_WIDTH, RECV_BANK_CODE);
        return notice;
    }

    /** 한 연결에서 전문 한 건을 보내고 길이 헤더에 지정된 응답 본문을 읽는다. */
    private static byte[] exchange(byte[] frame) throws IOException {

        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(HOST, PORT), TIMEOUT_MS);
            socket.setSoTimeout(TIMEOUT_MS);
            socket.getOutputStream().write(frame);

            DataInputStream input = new DataInputStream(socket.getInputStream());
            byte[] header = new byte[LENGTH_WIDTH];
            input.readFully(header);
            String lengthText = new String(header, US_ASCII);
            if (!lengthText.matches("[0-9]+")) throw new IOException("응답 길이 헤더가 숫자가 아닙니다.");
            int length = Integer.parseInt(lengthText);
            if (length < 1 || length > MAX_BODY_LENGTH) throw new IOException("응답 본문 길이가 허용 범위를 벗어났습니다.");

            byte[] body = new byte[length];
            input.readFully(body);
            return body;
        }
    }

    /** 계좌번호의 선행 0과 원래 길이를 유지하고 남은 폭은 공백으로 둔다. */
    private static void putAccount(byte[] notice, int offset, int width, String value) {

        if (!value.matches("[0-9]+")) throw new IllegalArgumentException("계좌번호 형식 오류. 위치 " + offset);
        put(notice, offset, width, value);
    }

    /** 금액을 필드 폭에 맞춰 앞을 0으로 채운다. */
    private static void putAmount(byte[] notice, int offset, int width, long value) {

        putDigits(notice, offset, width, String.format(Locale.ROOT, "%0" + width + "d", value));
    }

    /** 날짜, 은행코드, 일련번호 등 고정폭 숫자의 형식을 확인한다. */
    private static void putDigits(byte[] notice, int offset, int width, String value) {

        if (value.length() != width || !value.matches("[0-9]+")) {
            throw new IllegalArgumentException("고정폭 숫자 필드 오류. 위치 " + offset);
        }
        put(notice, offset, width, value);
    }

    /** 전문의 지정된 위치에 ASCII 필드 값을 복사한다. */
    private static void put(byte[] notice, int offset, int width, String value) {

        if (value.length() > width || !value.matches("[ -~]*")) {
            throw new IllegalArgumentException("전문 필드 길이 또는 문자 오류. 위치 " + offset);
        }
        byte[] bytes = value.getBytes(US_ASCII);
        System.arraycopy(bytes, 0, notice, offset, bytes.length);
    }
}
