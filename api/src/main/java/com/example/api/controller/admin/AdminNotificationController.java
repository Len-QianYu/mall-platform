package com.example.api.controller.admin;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.BindingResult;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.api.dto.OrderNotificationRequests;
import com.example.api.dto.AnnouncementRequests;
import com.example.api.exception.ValidateFailedException;
import com.example.api.service.AdminNotificationInboxService;
import com.example.api.service.AnnouncementService;
import com.example.api.utils.CurrentUser;
import com.example.api.utils.Pagination;
import com.example.api.utils.ResultTemplate;

@RestController
@RequestMapping("/admin/notification")
public class AdminNotificationController {
    private final AdminNotificationInboxService notifications;
    private final AnnouncementService announcements;

    public AdminNotificationController(AdminNotificationInboxService notifications, AnnouncementService announcements) {
        this.notifications = notifications;
        this.announcements = announcements;
    }

    @GetMapping("/recipients")
    public ResultTemplate recipients(@RequestParam(defaultValue = "") String keyword) {
        if (keyword.length() > 100) throw new ValidateFailedException("搜索内容不能超过100字");
        return new ResultTemplate().putPayload("recipients", this.announcements.recipients(keyword));
    }

    @PostMapping("/publish")
    public ResultTemplate publish(@RequestBody @Validated AnnouncementRequests.Publish fields,
        BindingResult bindingResult, @AuthenticationPrincipal Jwt jwt) {
        if (bindingResult.hasErrors()) throw new ValidateFailedException("请填写通知标题、内容和有效的发送对象");
        int count = this.announcements.publish(CurrentUser.id(jwt), fields);
        return new ResultTemplate().putPayload("recipientCount", count).putPayload("message", "通知已发布");
    }

    @GetMapping("/sent")
    public ResultTemplate sent(@RequestParam(defaultValue = "1") Integer page,
        @RequestParam(defaultValue = "20") Integer pageSize,
        @RequestParam(defaultValue = "") String audience, @AuthenticationPrincipal Jwt jwt) {
        if (!audience.isEmpty() && !"GROUP".equals(audience) && !"INDIVIDUAL".equals(audience))
            throw new ValidateFailedException("发送对象筛选不正确");
        Integer senderId = CurrentUser.id(jwt);
        Pagination pagination = Pagination.paginate(this.announcements.sentCount(senderId, audience), Math.min(pageSize, 100), page);
        return new ResultTemplate().putPayload("notifications", this.announcements.sent(senderId, audience, pagination))
            .putPayload("pagination", pagination);
    }

    @GetMapping
    public ResultTemplate index(@RequestParam(defaultValue = "1") Integer page,
        @RequestParam(defaultValue = "20") Integer pageSize,
        @RequestParam(defaultValue = "false") boolean unreadOnly,
        @RequestParam(defaultValue = "false") boolean readOnly, @AuthenticationPrincipal Jwt jwt) {
        if (unreadOnly && readOnly) throw new ValidateFailedException("已读和未读筛选不能同时启用");
        Integer userId = CurrentUser.id(jwt);
        int count = readOnly ? this.notifications.count(userId, unreadOnly, true) : this.notifications.count(userId, unreadOnly);
        Pagination pagination = Pagination.paginate(count, Math.min(pageSize, 100), page);
        ResultTemplate result = new ResultTemplate();
        result.putPayload("notifications", readOnly ? this.notifications.fetch(userId, unreadOnly, true, pagination)
            : this.notifications.fetch(userId, unreadOnly, pagination));
        result.putPayload("pagination", pagination);
        return result.putPayload("unreadCount", this.notifications.count(userId, true));
    }

    @GetMapping("/unread-count")
    public ResultTemplate unreadCount(@AuthenticationPrincipal Jwt jwt) {
        return new ResultTemplate().putPayload("unreadCount", this.notifications.count(CurrentUser.id(jwt), true));
    }

    @PostMapping("/read")
    public ResultTemplate read(@RequestBody @Validated OrderNotificationRequests.Read fields,
        BindingResult bindingResult, @AuthenticationPrincipal Jwt jwt) {
        if (bindingResult.hasErrors()) throw new ValidateFailedException("通知 ID 不正确");
        ResultTemplate result = new ResultTemplate();
        if (!this.notifications.markRead(CurrentUser.id(jwt), fields.id(), fields.type())) {
            result.setStatus(false);
            return result.putPayload("message", "通知不存在");
        }
        return result.putPayload("message", "已标为已读");
    }

    @PostMapping("/read-all")
    public ResultTemplate readAll(@AuthenticationPrincipal Jwt jwt) {
        this.notifications.markAllRead(CurrentUser.id(jwt));
        return new ResultTemplate().putPayload("message", "已全部标为已读");
    }

    @PostMapping("/delete")
    public ResultTemplate delete(@RequestBody @Validated OrderNotificationRequests.Delete fields,
        BindingResult bindingResult, @AuthenticationPrincipal Jwt jwt) {
        if (bindingResult.hasErrors()) throw new ValidateFailedException("通知 ID 不正确");
        ResultTemplate result = new ResultTemplate();
        if (!this.notifications.delete(CurrentUser.id(jwt), fields.id(), fields.type())) {
            result.setStatus(false);
            return result.putPayload("message", "通知不存在");
        }
        return result.putPayload("message", "通知已删除");
    }
}
