idf_component_register(SRCS "blink_example_main.c"
                       INCLUDE_DIRS "."
                       PRIV_REQUIRES esp_driver_spi esp_driver_i2c esp_driver_gpio esp_timer nvs_flash bt mbedtls)
