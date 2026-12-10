package com.example.api.controller;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.*;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import com.example.api.controller.admin.AdminSupportTicketController;
import com.example.api.dto.SupportRequests;
import com.example.api.exception.*;
import com.example.api.security.SecurityConfiguration;
import com.example.api.service.SupportTicketService;
import com.example.api.utils.ResultTemplate;

@WebMvcTest(controllers={SupportTicketController.class,AdminSupportTicketController.class})
@Import({SecurityConfiguration.class,SupportExceptionHandler.class})
class SupportTicketControllerTests {
    @Autowired MockMvc mvc;
    @MockitoBean SupportTicketService service;
    @MockitoBean JwtDecoder decoder;
    private void authenticate(String token,int id,String role) {
        when(decoder.decode(token)).thenReturn(Jwt.withTokenValue(token).header("alg","none").subject("test")
            .claim("userId",id).claim("role",role).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(3600)).build());
    }
    @Test void anonymousRequestsCannotCreateOrReadTickets() throws Exception {
        mvc.perform(post("/admin/support/tickets/test/delete")).andExpect(status().isUnauthorized());
        mvc.perform(get("/support/tickets")).andExpect(status().isUnauthorized());
        mvc.perform(post("/support/tickets").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isUnauthorized()); verifyNoInteractions(service);
    }
    @Test void normalUserCannotAccessStaffActions() throws Exception {
        authenticate("owner",7,"user");
        mvc.perform(post("/admin/support/tickets/test/claim").header(HttpHeaders.AUTHORIZATION,"Bearer owner"))
            .andExpect(status().isForbidden()); verifyNoInteractions(service);
        mvc.perform(post("/admin/support/tickets/test/delete").header(HttpHeaders.AUTHORIZATION,"Bearer owner"))
            .andExpect(status().isForbidden()); verifyNoInteractions(service);
    }
    @Test void userIdentityComesFromJwtAndCannotBeSuppliedInBody() throws Exception {
        authenticate("owner",7,"user");
        mvc.perform(post("/support/tickets").header(HttpHeaders.AUTHORIZATION,"Bearer owner")
            .contentType(MediaType.APPLICATION_JSON).content("""
                {"requestId":"request-0000000001","subject":"售后问题","content":"请帮我处理","userId":999,"assigneeId":10,"status":"RESOLVED"}
                """)).andExpect(status().isOk());
        verify(service).create(eq(7),eq(new SupportRequests.Create("request-0000000001","售后问题","请帮我处理",null,null)));
    }
    @Test void invalidRequestIsRejectedBeforeServiceRuns() throws Exception {
        authenticate("owner",7,"user");
        mvc.perform(post("/support/tickets").header(HttpHeaders.AUTHORIZATION,"Bearer owner")
            .contentType(MediaType.APPLICATION_JSON).content("{\"requestId\":\"short\",\"subject\":\" \" ,\"content\":\"问题\"}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value(false)); verifyNoInteractions(service);
    }
    @Test void adminsCanListAndReplyUsingTheirOwnIdentity() throws Exception {
        authenticate("staff",10,"admin");
        when(service.list(10,true,"WAITING",false,1,20)).thenReturn(new ResultTemplate());
        mvc.perform(get("/admin/support/tickets").param("status","WAITING").header(HttpHeaders.AUTHORIZATION,"Bearer staff"))
            .andExpect(status().isOk()); verify(service).list(10,true,"WAITING",false,1,20);
        mvc.perform(post("/admin/support/tickets/test/reply").header(HttpHeaders.AUTHORIZATION,"Bearer staff")
            .contentType(MediaType.APPLICATION_JSON).content("{\"requestId\":\"request-0000000002\",\"content\":\"已处理\"}"))
            .andExpect(status().isOk()); verify(service).reply(eq(10),eq(true),eq("test"),any());
    }
    @Test void deletionUsesTheAuthenticatedAdminIdentity() throws Exception {
        authenticate("staff",10,"admin");
        mvc.perform(post("/admin/support/tickets/test/delete").header(HttpHeaders.AUTHORIZATION,"Bearer staff"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(true));
        verify(service).deleteResolved(10,"test");
    }
    @Test void unresolvedAndMissingTicketDeletionReturnAnError() throws Exception {
        authenticate("staff",10,"admin");
        doThrow(new TradeFailedException("只有已解决的工单可以删除")).when(service).deleteResolved(10,"open");
        mvc.perform(post("/admin/support/tickets/open/delete").header(HttpHeaders.AUTHORIZATION,"Bearer staff"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.status").value(false));
        doThrow(new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"工单不存在或无权访问"))
            .when(service).deleteResolved(10,"missing");
        mvc.perform(post("/admin/support/tickets/missing/delete").header(HttpHeaders.AUTHORIZATION,"Bearer staff"))
            .andExpect(status().isNotFound());
    }
    @Test void claimConflictIsReportedAsConflict() throws Exception {
        authenticate("staff",10,"super_admin");
        when(service.claim(10,"test")).thenThrow(new TradeFailedException("该工单已由其他管理员接单"));
        mvc.perform(post("/admin/support/tickets/test/claim").header(HttpHeaders.AUTHORIZATION,"Bearer staff"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.payload.message").value("该工单已由其他管理员接单"));
    }
}
