package com.tomatolive.restaurant.api;

import com.tomatolive.common.exception.ResourceNotFoundException;
import com.tomatolive.restaurant.domain.MenuItem;
import com.tomatolive.restaurant.domain.Restaurant;
import com.tomatolive.restaurant.repository.MenuItemRepository;
import com.tomatolive.restaurant.repository.RestaurantRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/api/restaurants")
@Tag(name = "Restaurants", description = "Minimal restaurant and menu lookup for order creation")
public class RestaurantController {

    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;

    public RestaurantController(RestaurantRepository restaurantRepository, MenuItemRepository menuItemRepository) {
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
    }

    public record MenuItemResponse(Long id, Long restaurantId, String name, String description, BigDecimal price, boolean available) {
        public static MenuItemResponse from(MenuItem item) {
            return new MenuItemResponse(
                    item.getId(),
                    item.getRestaurant().getId(),
                    item.getName(),
                    item.getDescription(),
                    item.getPrice(),
                    item.isAvailable()
            );
        }
    }

    public record RestaurantResponse(Long id, String name, String address, BigDecimal latitude, BigDecimal longitude, boolean open) {
        public static RestaurantResponse from(Restaurant r) {
            return new RestaurantResponse(r.getId(), r.getName(), r.getAddress(), r.getLatitude(), r.getLongitude(), r.isOpen());
        }
    }

    @GetMapping
    @Operation(summary = "List restaurants")
    public List<RestaurantResponse> listRestaurants() {
        return restaurantRepository.findAll().stream().map(RestaurantResponse::from).toList();
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get restaurant details")
    public RestaurantResponse getRestaurant(@PathVariable Long id) {
        Restaurant r = restaurantRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Restaurant not found: " + id));
        return RestaurantResponse.from(r);
    }

    @GetMapping("/{id}/menu")
    @Operation(summary = "List menu items for a restaurant")
    public List<MenuItemResponse> getMenu(@PathVariable Long id) {
        if (!restaurantRepository.existsById(id)) {
            throw new ResourceNotFoundException("Restaurant not found: " + id);
        }
        return menuItemRepository.findByRestaurantIdAndAvailableTrue(id).stream()
                .map(MenuItemResponse::from)
                .toList();
    }
}
