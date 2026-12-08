package com.example.ordermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.ordermanagement.common.PageResponse;
import com.example.ordermanagement.inventory.VariantInventoryService;
import com.example.ordermanagement.product.CatalogModels;
import com.example.ordermanagement.product.CatalogModels.Card;
import com.example.ordermanagement.product.CatalogService;
import com.example.ordermanagement.product.ProductRequest;
import com.example.ordermanagement.product.ProductSearchQuery;
import com.example.ordermanagement.product.ProductService;
import com.example.ordermanagement.support.AuthenticatedIntegrationTest;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class CatalogPriceFilterIT extends AuthenticatedIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private ProductService products;
    @Autowired private CatalogService catalog;
    @Autowired private VariantInventoryService inventory;
    @Autowired private JdbcTemplate jdbc;

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE products,customer_orders,categories RESTART IDENTITY CASCADE");
    }

    @Test
    void publicHttpFilterMatchesMoreExpensiveSkuAndKeepsFullDisplayRange() throws Exception {
        Fixture keyboard = product("Keyboard", 500000, 800000);
        mvc.perform(get("/api/catalog/products").with(anonymous())
                        .param("minPrice", "700000").param("maxPrice", "900000").param("inStock", "true"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(keyboard.productId()))
                .andExpect(jsonPath("$.content[0].minPrice").value(500000))
                .andExpect(jsonPath("$.content[0].maxPrice").value(800000));
    }

    @ParameterizedTest
    @CsvSource({"800000,800000,true", "700000,,true", ",600000,true",
            "600000,700000,false", "800001,,false", ",499999,false"})
    void bothInclusiveBoundsMustMatchOneSkuRatherThanOverlapTheProductRange(String min, String max, boolean matches) {
        Fixture keyboard = product("Keyboard", 500000, 800000);
        var result = search(min, max, 0, 20, "price,asc");
        assertThat(result.totalElements()).isEqualTo(matches ? 1 : 0);
        if (matches) {
            assertThat(result.content()).extracting(Card::id).containsExactly(keyboard.productId());
            assertThat(result.content().getFirst().minPrice()).isEqualByComparingTo("500000");
            assertThat(result.content().getFirst().maxPrice()).isEqualByComparingTo("800000");
        } else {
            assertThat(result.content()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"inactive", "unconfirmed"})
    void hiddenOrUnconfirmedMatchingSkuCannotQualifyPublicProduct(String state) {
        Fixture keyboard = product("Keyboard", 500000, 800000);
        // Explicit valid database fixtures for inactive and legacy/unconfirmed inventory.
        if (state.equals("inactive")) {
            jdbc.update("UPDATE product_variants SET active=false WHERE id=?", keyboard.expensiveVariantId());
        } else {
            jdbc.update("UPDATE product_variants SET currency=NULL WHERE id=?", keyboard.expensiveVariantId());
        }
        assertThat(search("700000", "900000", 0, 20, "price,asc").content()).isEmpty();
        var unfiltered = search(null, null, 0, 20, "price,asc");
        assertThat(unfiltered.totalElements()).isEqualTo(1);
        assertThat(unfiltered.content().getFirst().minPrice()).isEqualByComparingTo("500000");
        assertThat(unfiltered.content().getFirst().maxPrice()).isEqualByComparingTo("500000");
    }

    @Test
    void filteringPrecedesCountAndPaginationWithoutDuplicateProductsAndPreservesPriceSort() {
        Fixture first = product("Keyboard A", 500000, 800000);
        Fixture second = product("Keyboard B", 500000, 850000);
        Fixture third = product("Keyboard C", 700000, 900000); // Both SKUs match; count this Product once.
        product("Keyboard outside", 600000, 650000);
        List<Long> expected = List.of(first.productId(), second.productId(), third.productId());
        for (int page = 0; page < 3; page++) {
            var result = search("700000", "900000", page, 1, "price,asc");
            assertThat(result.totalElements()).isEqualTo(3);
            assertThat(result.totalPages()).isEqualTo(3);
            assertThat(result.content()).extracting(Card::id).containsExactly(expected.get(page));
            assertThat(result.last()).isEqualTo(page == 2);
        }
        var empty = search("700000", "900000", 3, 1, "price,asc");
        assertThat(empty.content()).isEmpty();
        assertThat(empty.totalElements()).isEqualTo(3);
        assertThat(empty.last()).isTrue();
        assertThat(search("700000", "900000", 0, 20, "price,desc").content())
                .extracting(Card::id).containsExactly(third.productId(), first.productId(), second.productId());
    }

    @Test
    void categoryKeywordAndParentVisibilityStillCombineWithSkuPricePredicate() {
        Fixture keyboard = product("Matching keyboard", 500000, 800000);
        product("Matching keyboard outside category", 500000, 800000);
        Fixture unrelated = product("Unrelated keyboard", 500000, 800000);
        var category = catalog.saveCategory(null, new CatalogModels.CategoryInput("keyboards", "Keyboards", null, true));
        catalog.assign(keyboard.productId(), new CatalogModels.Assignment(category.id(), null));
        catalog.assign(unrelated.productId(), new CatalogModels.Assignment(category.id(), null));
        var query = new ProductSearchQuery("matching", money("700000"), money("900000"), null, 0, 20, "price,asc");
        assertThat(catalog.search(query, category.id(), "en", false).content())
                .extracting(Card::id).containsExactly(keyboard.productId());
        jdbc.update("UPDATE products SET active=false WHERE id=?", keyboard.productId());
        assertThat(catalog.search(query, category.id(), "en", false).content()).isEmpty();
        assertThat(catalog.search(query, category.id(), "en", true).totalElements()).isEqualTo(1);
        jdbc.update("UPDATE products SET active=true WHERE id=?", keyboard.productId());
        catalog.saveCategory(category.id(), new CatalogModels.CategoryInput("keyboards", "Keyboards", null, false));
        assertThat(catalog.search(query, category.id(), "en", false).content()).isEmpty();
    }

    @Test
    void unboundedAdminSearchKeepsDraftsButUnknownCurrencyCannotMatchVndBounds() {
        long draft = products.create(new ProductRequest("Draft", null, money("800000"), 1)).id();
        var unbounded = new ProductSearchQuery(null, null, null, null, 0, 20, null);
        var result = catalog.search(unbounded, null, "vi", true);
        assertThat(result.content()).extracting(Card::id).containsExactly(draft);
        assertThat(result.content().getFirst().minPrice()).isNull();
        assertThat(catalog.search(unbounded, null, "vi", false).content()).isEmpty();
        var bounded = new ProductSearchQuery(null, money("700000"), money("900000"), null, 0, 20, null);
        assertThat(catalog.search(bounded, null, "vi", true).content()).isEmpty();
    }

    @Test
    void stockFilterRemainsProductLevelInsteadOfSilentlyChangingToMatchingSkuStock() {
        Fixture keyboard = product("Keyboard", 500000, 800000);
        inventory.change(keyboard.expensiveVariantId(), -2, "Catalog test fixture", null, false);
        var query = new ProductSearchQuery(null, money("700000"), money("900000"), true, 0, 20, null);
        var result = catalog.search(query, null, "vi", false);
        assertThat(result.totalElements()).isEqualTo(1);
        assertThat(result.content().getFirst().stockQuantity()).isEqualTo(3);
    }

    private PageResponse<Card> search(String min, String max, int page, int size, String sort) {
        return catalog.search(new ProductSearchQuery(null, money(min), money(max), null, page, size, sort), null, "vi", false);
    }

    private Fixture product(String name, long cheapPrice, long expensivePrice) {
        long product = products.create(new ProductRequest(name, null, BigDecimal.valueOf(cheapPrice), 3)).id();
        long initial = jdbc.queryForObject("SELECT id FROM product_variants WHERE product_id=?", Long.class, product);
        long option = catalog.addOption(product, new CatalogModels.OptionInput("color", "Color", null));
        long black = catalog.addValue(product, option, new CatalogModels.ValueInput("black", "Black", null));
        long white = catalog.addValue(product, option, new CatalogModels.ValueInput("white", "White", null));
        catalog.saveVariant(product, initial, new CatalogModels.VariantInput("BLACK-" + product,
                BigDecimal.valueOf(cheapPrice), true, List.of(black)));
        var expensive = catalog.saveVariant(product, null, new CatalogModels.VariantInput("WHITE-" + product,
                BigDecimal.valueOf(expensivePrice), true, List.of(white)));
        inventory.change(expensive.id(), 2, "Catalog test fixture", null, true);
        return new Fixture(product, expensive.id());
    }

    private BigDecimal money(String value) { return value == null ? null : new BigDecimal(value); }
    private record Fixture(long productId, long expensiveVariantId) { }
}
