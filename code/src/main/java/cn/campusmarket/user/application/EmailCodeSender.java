package cn.campusmarket.user.application;

/** Delivers the code; throws a runtime exception if the delivery attempt fails. */
@FunctionalInterface
public interface EmailCodeSender {
    void send(String normalizedEmail, String code);
}
