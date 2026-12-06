import java.net.URI;
import java.net.http.*;
import java.time.Duration;

/** Minimal JRE-only image/Quadlet health command. */
public final class HealthProbe {
    public static void main(String[] args){
        int status=1;
        try(var client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()){
            var request=HttpRequest.newBuilder(URI.create(args[0])).timeout(Duration.ofSeconds(3)).GET().build();
            status=client.send(request,HttpResponse.BodyHandlers.discarding()).statusCode()==200?0:1;
        }catch(Exception ignored){ /* Health exit status only. */ }
        System.exit(status);
    }
}
