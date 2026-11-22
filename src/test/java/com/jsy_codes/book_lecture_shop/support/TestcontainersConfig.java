package com.jsy_codes.book_lecture_shop.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * 테스트용 MySQL 컨테이너를 스프링 빈으로 등록한다.
 * <p>
 * {@code @ServiceConnection}이 붙어 있으면 스프링 부트가 컨테이너의 접속 정보(포트, 계정)를
 * DataSource와 Flyway에 자동으로 연결한다. 그래서 테스트용 설정 파일이 따로 필요 없다.
 * 컨테이너는 스프링 컨텍스트와 함께 시작/종료되고, 같은 컨텍스트를 쓰는 테스트 클래스끼리 공유된다.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfig {

    // 로컬/운영과 같은 DB 버전을 쓴다 (docker-compose.yml과 동일)
    @Bean
    @ServiceConnection
    MySQLContainer<?> mysqlContainer() {
        return new MySQLContainer<>(DockerImageName.parse("mysql:8.0"));
    }

    // 진도 버퍼(Redis). 접속 정보는 @ServiceConnection이 spring.data.redis에 자동으로 연결한다
    @Bean
    @ServiceConnection(name = "redis")
    GenericContainer<?> redisContainer() {
        return new GenericContainer<>(DockerImageName.parse("redis:7")).withExposedPorts(6379);
    }
}
