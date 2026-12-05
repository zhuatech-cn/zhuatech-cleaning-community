package cn.zhuatech.cleaning;

import org.junit.jupiter.api.Test;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 首启期间探针不得报 UP，且业务请求不能早于账号引导事务进入。
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/ */
class ReadinessTest {
    @Test
    void startupRejectsProbeAndLoginWithoutCallingBusinessHandlers() throws Exception {
        var life=mock(ApplicationAvailability.class);
        when(life.getReadinessState()).thenReturn(ReadinessState.REFUSING_TRAFFIC);
        var filter=new WebHeaders(life);
        for(String route:new String[]{"/api/login","/api/health","/api/orders"}) {
            var response=new MockHttpServletResponse();var chain=new MockFilterChain();
            filter.doFilter(new MockHttpServletRequest("GET",route),response,chain);
            assertEquals(503,response.getStatus());assertEquals("1",response.getHeader("Retry-After"));
            assertTrue(response.getContentAsString().contains("NOT_READY"));assertNull(chain.getRequest());
        }
        when(life.getReadinessState()).thenReturn(ReadinessState.ACCEPTING_TRAFFIC);
        var request=new MockHttpServletRequest("GET","/api/health");var chain=new MockFilterChain();
        filter.doFilter(request,new MockHttpServletResponse(),chain);assertSame(request,chain.getRequest());
    }
}
