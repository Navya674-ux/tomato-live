package com.tomatolive.eval.service;

import com.tomatolive.common.exception.ForbiddenException;
import com.tomatolive.common.exception.UnauthorizedException;
import com.tomatolive.config.AppProperties;
import com.tomatolive.dispatch.redis.RiderGeoIndex;
import com.tomatolive.eval.api.EvalDtos.CustomerActor;
import com.tomatolive.eval.api.EvalDtos.EvalActorsRequest;
import com.tomatolive.eval.api.EvalDtos.EvalActorsResponse;
import com.tomatolive.eval.api.EvalDtos.RestaurantActor;
import com.tomatolive.eval.api.EvalDtos.RiderActor;
import com.tomatolive.restaurant.domain.MenuItem;
import com.tomatolive.restaurant.domain.Restaurant;
import com.tomatolive.restaurant.repository.MenuItemRepository;
import com.tomatolive.restaurant.repository.RestaurantRepository;
import com.tomatolive.rider.domain.Rider;
import com.tomatolive.rider.repository.RiderRepository;
import com.tomatolive.security.JwtService;
import com.tomatolive.user.domain.Role;
import com.tomatolive.user.domain.User;
import com.tomatolive.user.repository.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class EvalService {

    private static final BigDecimal DEFAULT_MENU_PRICE = new BigDecimal("250.00");
    private static final BigDecimal OFFSET_STEP = new BigDecimal("0.0005");
    private static final int DEFAULT_RIDER_CAPACITY = 2;

    private final AppProperties appProperties;
    private final UserRepository userRepository;
    private final RiderRepository riderRepository;
    private final RestaurantRepository restaurantRepository;
    private final MenuItemRepository menuItemRepository;
    private final RiderGeoIndex riderGeoIndex;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final Clock clock;

    public EvalService(
            AppProperties appProperties,
            UserRepository userRepository,
            RiderRepository riderRepository,
            RestaurantRepository restaurantRepository,
            MenuItemRepository menuItemRepository,
            RiderGeoIndex riderGeoIndex,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            Clock clock
    ) {
        this.appProperties = appProperties;
        this.userRepository = userRepository;
        this.riderRepository = riderRepository;
        this.restaurantRepository = restaurantRepository;
        this.menuItemRepository = menuItemRepository;
        this.riderGeoIndex = riderGeoIndex;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.clock = clock;
    }

    @Transactional
    public EvalActorsResponse provisionActors(EvalActorsRequest request, String evalKeyHeader) {
        verifyEvalAccess(evalKeyHeader);

        String batchId = UUID.randomUUID().toString().substring(0, 8);
        int riderCapacity = request.riderCapacity() != null ? request.riderCapacity() : DEFAULT_RIDER_CAPACITY;
        BigDecimal baseLat = request.near().lat().setScale(7, RoundingMode.HALF_UP);
        BigDecimal baseLng = request.near().lng().setScale(7, RoundingMode.HALF_UP);
        Instant now = Instant.now(clock);

        List<RiderActor> riders = new ArrayList<>(request.riders());
        for (int i = 0; i < request.riders(); i++) {
            String email = "eval-rider-" + batchId + "-" + (i + 1) + "@eval.tomatolive.local";
            User user = createUser(email, "Eval Rider " + (i + 1), Role.RIDER);
            Rider rider = riderRepository.save(new Rider(user, "BIKE", riderCapacity));

            BigDecimal lat = baseLat.add(OFFSET_STEP.multiply(BigDecimal.valueOf(i + 1))).setScale(7, RoundingMode.HALF_UP);
            BigDecimal lng = baseLng.add(OFFSET_STEP.multiply(BigDecimal.valueOf(i + 1))).setScale(7, RoundingMode.HALF_UP);
            rider.updateLocation(lat, lng, now);
            riderGeoIndex.updateRiderLocation(rider.getId(), lat.doubleValue(), lng.doubleValue(), now, rider.hasRemainingCapacity());

            String token = jwtService.generateToken(user.getId(), user.getEmail(), user.getRole()).token();
            riders.add(new RiderActor(String.valueOf(rider.getId()), token, rider.getMaxCapacity()));
        }

        List<RestaurantActor> restaurants = new ArrayList<>(request.restaurants());
        for (int i = 0; i < request.restaurants(); i++) {
            String email = "eval-restaurant-" + batchId + "-" + (i + 1) + "@eval.tomatolive.local";
            User user = createUser(email, "Eval Restaurant " + (i + 1), Role.RESTAURANT);

            BigDecimal lat = baseLat.add(OFFSET_STEP.multiply(BigDecimal.valueOf(i))).setScale(7, RoundingMode.HALF_UP);
            BigDecimal lng = baseLng.add(OFFSET_STEP.multiply(BigDecimal.valueOf(i))).setScale(7, RoundingMode.HALF_UP);
            Restaurant restaurant = restaurantRepository.save(new Restaurant(
                    user,
                    "Eval Kitchen " + batchId + "-" + (i + 1),
                    "Eval Street " + (i + 1),
                    lat,
                    lng
            ));
            // Ensure each provisioned restaurant has a valid menu item for immediate order creation
            menuItemRepository.save(new MenuItem(
                    restaurant,
                    "Margherita Pizza",
                    "Default evaluation menu item",
                    DEFAULT_MENU_PRICE
            ));

            String token = jwtService.generateToken(user.getId(), user.getEmail(), user.getRole()).token();
            restaurants.add(new RestaurantActor(String.valueOf(restaurant.getId()), token));
        }

        List<CustomerActor> customers = new ArrayList<>(request.customers());
        for (int i = 0; i < request.customers(); i++) {
            String email = "eval-customer-" + batchId + "-" + (i + 1) + "@eval.tomatolive.local";
            User user = createUser(email, "Eval Customer " + (i + 1), Role.CUSTOMER);
            String token = jwtService.generateToken(user.getId(), user.getEmail(), user.getRole()).token();
            customers.add(new CustomerActor(String.valueOf(user.getId()), token));
        }

        return new EvalActorsResponse(riders, restaurants, customers);
    }

    private void verifyEvalAccess(String evalKeyHeader) {
        if (!appProperties.eval().enabled()) {
            throw new ForbiddenException("Evaluation endpoints are disabled");
        }
        String configuredKey = appProperties.eval().apiKey();
        if (configuredKey == null || configuredKey.isBlank()) {
            throw new UnauthorizedException("Evaluation API key is not configured");
        }
        if (evalKeyHeader == null || evalKeyHeader.isBlank()) {
            throw new UnauthorizedException("Missing X-Eval-Key header");
        }
        boolean match = MessageDigest.isEqual(
                configuredKey.getBytes(StandardCharsets.UTF_8),
                evalKeyHeader.trim().getBytes(StandardCharsets.UTF_8)
        );
        if (!match) {
            throw new UnauthorizedException("Invalid X-Eval-Key header");
        }
    }

    private User createUser(String email, String name, Role role) {
        String randomPassword = "Eval!" + UUID.randomUUID();
        return userRepository.save(new User(
                email,
                passwordEncoder.encode(randomPassword),
                name,
                role
        ));
    }
}
