package lab;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.net.*;
import java.util.Set;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
class LocalOnly extends OncePerRequestFilter implements WebServerFactoryCustomizer<TomcatServletWebServerFactory>, Ordered {
    public int getOrder() { return Ordered.LOWEST_PRECEDENCE; }

    public void customize(TomcatServletWebServerFactory server) {
        try {
            server.setAddress(InetAddress.getByAddress(new byte[]{127,0,0,1}));
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
        server.addContextCustomizers(ctx -> {
            var manager = new org.apache.catalina.session.StandardManager();
            manager.setMaxActiveSessions(128);
            ctx.setManager(manager);
        });
    }

    static boolean allowed(String host,int port) {
        return LoopbackGuard.allowed(host,port);
    }

    @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
            throws IOException,ServletException {
        if (!LoopbackGuard.local(req.getRemoteAddr()) || !allowed(req.getHeader("Host"),req.getLocalPort())) {
            res.sendError(403);
            return;
        }
        if ("POST".equals(req.getMethod()) && (req.getContentLengthLong()>4096)) {
            res.sendError(413);
            return;
        }
        if ("POST".equals(req.getMethod()) && req.getContentLengthLong()<0) {
            byte[] bytes = req.getInputStream().readNBytes(4097);
            if (bytes.length>4096) {
                res.sendError(413);
                return;
            }
            var input = new java.io.ByteArrayInputStream(bytes);
            req = new HttpServletRequestWrapper(req) {
                final ServletInputStream stream = new ServletInputStream() {
                    public int read() { return input.read(); }
                    public boolean isFinished() { return input.available()==0; }
                    public boolean isReady() { return true; }
                    public void setReadListener(ReadListener l) { throw new UnsupportedOperationException(); }
                };
                public ServletInputStream getInputStream() { return stream; }
            };
        }
        chain.doFilter(req,res);
    }
}
