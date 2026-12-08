package com.hakira.ledger.auth.manager;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.hakira.common.constants.ActStatusEnum;
import com.hakira.ledger.auth.mapper.HakiraUserMapper;
import com.hakira.ledger.auth.mapper.RbacMapper;
import com.hakira.ledger.auth.pojo.dao.HakiraUser;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsPasswordService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.provisioning.UserDetailsManager;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.util.ArrayList;
import java.util.List;

/**
 * @BelongsProject: hakira-ledger-auth
 * @BelongsPackage: com.hakira.ledger.auth.manager
 * @Author: hakiraKafka
 * @CreateTime: 2024-02-01  12:37:40
 * @Description: TODO
 * @Version: 1.0
 */
@Component
@Slf4j
public class DBUserManager implements UserDetailsManager, UserDetailsPasswordService {
    @Resource
    private HakiraUserMapper HakiraUserMapper;

    @Resource
    private RbacMapper rbacMapper;

    @Override
    public UserDetails updatePassword(UserDetails user, String newPassword) {
        return null;
    }

    /**
     * @description: 创建用户
     * @author: hakiraKafka
     * @date: 2024/2/1 17:47
     * @param: user
     **/
    @Override
    public void createUser(UserDetails user) {
        try {
            HakiraUser HakiraUser = new HakiraUser();
            HakiraUser.setUsername(user.getUsername());
            HakiraUser.setPassword(user.getPassword());
            HakiraUser.setStatus(ActStatusEnum.STATUS_NORMAL.getCode());
            HakiraUserMapper.insert(HakiraUser);
        } catch (Exception e) {
            log.error("hakira_user新增用户失败，错误信息：" + ExceptionUtils.getStackTrace(e));
            throw new RuntimeException(e);
        }
    }

    @Override
    public void updateUser(UserDetails user) {

    }

    @Override
    public void deleteUser(String username) {

    }

    @Override
    public void changePassword(String oldPassword, String newPassword) {

    }

    @Override
    public boolean userExists(String username) {
        return false;
    }

    /**
     * @description: 从数据库中加载用户信息
     * @author: hakiraKafka
     * @date: 2024/2/1 12:38
     * @param: username
     * @return: org.springframework.security.core.userdetails.UserDetails
     **/
    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        QueryWrapper<HakiraUser> HakiraUserQueryWrapper = new QueryWrapper<>();
        HakiraUserQueryWrapper.eq("username", username);
        HakiraUser HakiraUser = HakiraUserMapper.selectOne(HakiraUserQueryWrapper);
        if (null == HakiraUser) {
            throw new UsernameNotFoundException(username + "用户不存在");
        } else {
//            Collection<GrantedAuthority> HakiraUserAuthorities = new ArrayList<>();
//            HakiraUserAuthorities.add(new GrantedAuthority() {
//                @Override
//                public String getAuthority() {
//                    return "USER_ADD";
//                }
//            });
//            HakiraUserAuthorities.add(() -> "USER_QUERY");
//            boolean isEnable = HakiraUser.getStatus() == 1 ? true : false;
//            User user = new User(
//                    HakiraUser.getUsername(),
//                    HakiraUser.getPassword(),
//                    isEnable,// 用户账号状态是否启用
//                    true,// 用户账号是否过期
//                    true,// 用户凭证是否过期
//                    true,// 用户是否未被锁定
//                    HakiraUserAuthorities
//            );

            List<GrantedAuthority> authorities = new ArrayList<>();
            List<String> roleCodes = rbacMapper.selectRoleCodesByUserId(HakiraUser.getId());
            List<String> permCodes = rbacMapper.selectPermCodesByUserId(HakiraUser.getId());
            for (String role : roleCodes) {
                authorities.add(new SimpleGrantedAuthority("ROLE_" + role));
            }
            for (String perm : permCodes) {
                authorities.add(new SimpleGrantedAuthority(perm));
            }
            if (authorities.isEmpty()) {
                authorities.add(new SimpleGrantedAuthority("ROLE_USER"));
                authorities.add(new SimpleGrantedAuthority("USER_SELECT"));
            }
            return User.withUsername(HakiraUser.getUsername())
                    .password(HakiraUser.getPassword())
                    .disabled(!Integer.valueOf(1).equals(HakiraUser.getStatus()))
                    .credentialsExpired(false)
                    .accountLocked(false)
                    .authorities(authorities)
                    .build();
        }
    }
}
