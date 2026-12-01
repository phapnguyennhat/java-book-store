package com.example.book_store.bank;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class BankControllerTests {
    @Autowired
    MockMvc mvc;

    @Test
    void listsAllSeededBanksWithoutLogin() throws Exception {
        mvc.perform(get("/api/banks"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(76))
                .andExpect(jsonPath("$[?(@.code == 'VCB')].bin").value("970436"))
                .andExpect(jsonPath("$[?(@.code == 'VCB')].shortName").value("Vietcombank"));
    }
}
