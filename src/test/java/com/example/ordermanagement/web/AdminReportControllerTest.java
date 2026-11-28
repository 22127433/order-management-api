package com.example.ordermanagement.web;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.ordermanagement.auth.UserRepository;
import com.example.ordermanagement.report.AdminReportController;
import com.example.ordermanagement.report.AdminReportService;
import com.example.ordermanagement.security.SecurityConfig;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(AdminReportController.class)
@Import(SecurityConfig.class)
class AdminReportControllerTest {
    @Autowired private MockMvc mvc;
    @MockitoBean private AdminReportService reports;
    @MockitoBean private JwtDecoder decoder;
    @MockitoBean private UserRepository users;

    @ParameterizedTest
    @ValueSource(strings = {"sales/summary", "sales/daily", "sales/top-products", "inventory/low-stock", "inventory/adjustments"})
    void everyReportRequiresAdmin(String path) throws Exception {
        mvc.perform(get("/api/admin/reports/" + path)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/reports/" + path).with(user("2").roles("CUSTOMER"))).andExpect(status().isForbidden());
        verifyNoInteractions(reports);
    }

    @Test
    void adminRequestsBindDefaultsWithoutAClientOwner() throws Exception {
        mvc.perform(get("/api/admin/reports/sales/summary").with(user("1").roles("ADMIN"))).andExpect(status().isOk());
        mvc.perform(get("/api/admin/reports/sales/daily").with(user("1").roles("ADMIN"))).andExpect(status().isOk());
        mvc.perform(get("/api/admin/reports/sales/top-products").with(user("1").roles("ADMIN"))).andExpect(status().isOk());
        mvc.perform(get("/api/admin/reports/inventory/low-stock").with(user("1").roles("ADMIN"))).andExpect(status().isOk());
        mvc.perform(get("/api/admin/reports/inventory/adjustments").with(user("1").roles("ADMIN"))).andExpect(status().isOk());
        verify(reports).summary(null, null);
        verify(reports).daily(null, null, 31);
        verify(reports).topProducts(null, null, 10);
        verify(reports).lowStock(5, true, 20);
        verify(reports).adjustments(null, null);
    }

    @Test
    void bindsInclusiveCalendarDatesAndExplicitLimitsAndAvailability() throws Exception {
        mvc.perform(get("/api/admin/reports/sales/daily").with(user("1").roles("ADMIN"))
                .param("from", "2026-11-01").param("to", "2026-11-02").param("limit", "2")).andExpect(status().isOk());
        mvc.perform(get("/api/admin/reports/inventory/low-stock").with(user("1").roles("ADMIN"))
                .param("threshold", "0").param("active", "false").param("limit", "1")).andExpect(status().isOk());
        verify(reports).daily(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 2), 2);
        verify(reports).lowStock(0, false, 1);
    }

    @ParameterizedTest
    @CsvSource({"sales/summary,from,not-a-date", "sales/summary,to,2026-02-30",
            "sales/daily,from,2026-11-01T00:00:00Z", "sales/daily,limit,0", "sales/daily,limit,367",
            "sales/top-products,limit,101", "sales/top-products,limit,-1", "inventory/low-stock,threshold,-1",
            "inventory/low-stock,threshold,2147483648", "inventory/low-stock,active,wrong", "inventory/low-stock,limit,101"})
    void rejectsMalformedBindingAndNumericLimits(String path, String parameter, String value) throws Exception {
        mvc.perform(get("/api/admin/reports/" + path).with(user("1").roles("ADMIN")).param(parameter, value))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(reports);
    }
}
