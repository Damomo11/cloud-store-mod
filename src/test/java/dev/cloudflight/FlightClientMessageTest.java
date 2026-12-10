package dev.cloudflight;

public final class FlightClientMessageTest {
    private static void expect(Throwable failure,String expected){
        String actual=FlightClient.message(failure);
        if(!expected.equals(actual))throw new AssertionError(expected+" != "+actual);
    }
    public static void main(String[] args){
        expect(new ExceptionInInitializerError(),"ExceptionInInitializerError");
        expect(new NullPointerException(),"NullPointerException");
        expect(new ExceptionInInitializerError(new IllegalStateException("配置不可用")),"配置不可用");
        expect(new java.lang.reflect.InvocationTargetException(new Exception("根因")),"根因");
        var blank=new Exception(" ");var missing=new IllegalStateException("null",blank);blank.initCause(missing);
        expect(blank,"IllegalStateException");
        System.out.println("Passed readable failure messages, initializer causes and cause cycles");
    }
}
