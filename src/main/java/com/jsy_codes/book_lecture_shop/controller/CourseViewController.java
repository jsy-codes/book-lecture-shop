package com.jsy_codes.book_lecture_shop.controller;

import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.course.CourseEpisode;
import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.service.CourseEpisodeService;
import com.jsy_codes.book_lecture_shop.service.CourseService;
import com.jsy_codes.book_lecture_shop.service.EnrollmentService;
import com.jsy_codes.book_lecture_shop.util.YoutubeUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;


@Controller
@RequiredArgsConstructor
@RequestMapping("/courses")
public class CourseViewController {

    private final CourseService courseService;
    private final CourseEpisodeService episodeService;
    private final EnrollmentService enrollmentService;

    @GetMapping
    public String myCourses(@AuthenticationPrincipal CustomUserDetails user,
                            @RequestParam(value = "categoryType", required = false) CategoryType categoryType,
                            Model model) {
        model.addAttribute("courses", courseService.getCourseList(categoryType));
        model.addAttribute("loginUser", user.getUser());
        return "course/author-course-list";
    }

    @GetMapping("/{courseId}")
    public String courseDetail(@PathVariable Long courseId, Model model) {
        Course course = courseService.getCourse(courseId);
        model.addAttribute("course", course);
        model.addAttribute("episodes", episodeService.getEpisodes(courseId));
        return "course/course-detail";
    }

    @GetMapping("/{courseId}/play/{episodeId}")
    public String playEpisode(@AuthenticationPrincipal CustomUserDetails user,
                              @PathVariable Long courseId,
                              @PathVariable Long episodeId,
                              Model model) {

        if (!enrollmentService.hasAccess(user.getUserId(), courseId)) {
            throw new AccessDeniedException("No access to this course");
        }

        CourseEpisode episode = episodeService.findByIdAndCourseId(courseId, episodeId);


        model.addAttribute("episode", episode);
        model.addAttribute("courseId", courseId);     // 진도 API 주소를 만들 때 쓴다
        model.addAttribute("episodeId", episodeId);

        // 재생용 YouTube URL
        model.addAttribute("youtubeId", YoutubeUtil.extractId(episode.getYoutubeUrl()));

        return "course/course-player";
    }
}
