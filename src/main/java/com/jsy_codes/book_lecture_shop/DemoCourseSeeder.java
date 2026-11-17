package com.jsy_codes.book_lecture_shop;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.course.CourseEpisode;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.service.CourseEpisodeService;
import com.jsy_codes.book_lecture_shop.service.CourseService;
import com.jsy_codes.book_lecture_shop.service.ItemCourseService;
import com.jsy_codes.book_lecture_shop.service.OrderService;
import com.jsy_codes.book_lecture_shop.service.UserService;
import com.jsy_codes.book_lecture_shop.service.payment.PaymentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * 화면에서 강의 재생과 진도 저장을 직접 확인하기 위한 데모 데이터(로컬 개발용).
 * 기본은 꺼져 있고 {@code app.seed.demo-course=true}일 때만 동작한다(테스트와 운영에는 영향이 없다).
 * <pre>./gradlew bootRun --args="--app.seed.demo-course=true"</pre>
 * 강의 1개(영상 19초)와 그 교재를 만들고, user1이 교재를 주문/결제해 수강권을 갖게 한다. 이미 만들었으면 건너뛴다.
 */
@Slf4j
@Profile("dev")
@Component
@ConditionalOnProperty(name = "app.seed.demo-course", havingValue = "true")
@RequiredArgsConstructor
public class DemoCourseSeeder implements ApplicationRunner {

    static final String COURSE_TITLE = "[데모] 진도 저장 확인용 강의";
    /** YouTube 최초의 영상("Me at the zoo", 19초). 짧아서 90% 완료 지점(17.1초)까지 바로 볼 수 있다. */
    static final String VIDEO_URL = "https://www.youtube.com/watch?v=jNQXAC9IVRw";
    static final int VIDEO_SECONDS = 19;

    private final UserService userService;
    private final CourseService courseService;
    private final CourseEpisodeService episodeService;
    private final ItemCourseService itemCourseService;
    private final ItemRepository itemRepository;
    private final OrderService orderService;
    private final PaymentService paymentService;
    private final JdbcTemplate jdbc;

    @Override
    public void run(ApplicationArguments args) {
        Integer exists = jdbc.queryForObject("select count(*) from course where title = ?", Integer.class, COURSE_TITLE);
        if (exists != null && exists > 0) {
            log.info("데모 강의가 이미 있어 건너뜁니다.");
            return;
        }

        User author = userService.findByEmail("admin@bookify.com");
        User viewer = userService.findByEmail("user1@bookify.com");

        Book book = new Book();
        book.setName("[데모] 진도 저장 확인용 교재");
        book.setPrice(1000);
        book.setStockQuantity(100);
        book.setAuthor(author);
        itemRepository.save(book);

        Course course = courseService.createCourse(author, COURSE_TITLE, "재생 위치 저장과 이어보기 확인", "데모 데이터입니다.", CategoryType.SQLD);
        itemCourseService.assignBooksToCourse(course.getId(), List.of(book.getId()));
        courseService.publish(course.getId());
        CourseEpisode episode = episodeService.addEpisode(course.getId(), "데모 1강 (19초)", 1, VIDEO_URL);
        jdbc.update("update course_episode set duration_seconds = ? where id = ?", VIDEO_SECONDS, episode.getId());

        Long orderId = orderService.order(viewer.getId(), book.getId(), 1);
        paymentService.pay(viewer.getId(), orderId, UUID.randomUUID().toString());   // 결제가 끝나면 수강권이 생긴다

        log.info("데모 강의 준비 완료. user1@bookify.com / password1 로 로그인한 뒤 http://localhost:8080/courses/{}/play/{} 를 여세요.",
                course.getId(), episode.getId());
    }
}
